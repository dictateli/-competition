package com.heliu.ai.workflow.service;

import com.heliu.ai.ai.api.AiAnswer;
import com.heliu.ai.ai.api.AiRequest;
import com.heliu.ai.ai.api.LargeLanguageModel;
import com.heliu.ai.common.BusinessException;
import com.heliu.ai.common.WorkspaceContext;
import com.heliu.ai.notification.service.NotificationService;
import com.heliu.ai.workflow.api.WorkflowDtos;
import com.heliu.ai.workflow.domain.WorkflowDefinitionEntity;
import com.heliu.ai.workflow.domain.WorkflowDefinitionRepository;
import com.heliu.ai.workflow.domain.WorkflowRunEntity;
import com.heliu.ai.workflow.domain.WorkflowRunRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.heliu.ai.project.api.ProjectDtos;
import com.heliu.ai.project.domain.TaskPriority;
import com.heliu.ai.project.service.ProjectService;

@Service
public class WorkflowService {
    private final WorkflowDefinitionRepository definitionRepository;
    private final WorkflowRunRepository runRepository;
    private final LargeLanguageModel languageModel;
    private final ProjectService projects;
    private final ObjectMapper json;
    private final NotificationService notificationService;

    public WorkflowService(
            WorkflowDefinitionRepository definitionRepository,
            WorkflowRunRepository runRepository,
            LargeLanguageModel languageModel,
            NotificationService notificationService, ProjectService projects, ObjectMapper json
    ) {
        this.definitionRepository = definitionRepository;
        this.runRepository = runRepository;
        this.languageModel = languageModel;
        this.notificationService = notificationService;
        this.projects = projects;
        this.json = json;
    }

    @Transactional
    public WorkflowDtos.WorkflowResponse create(WorkflowDtos.CreateWorkflowRequest request) {
        WorkflowDefinitionEntity entity = new WorkflowDefinitionEntity(
                WorkspaceContext.newId("wf"),
                WorkspaceContext.current(),
                request.name().trim(),
                request.triggerType().trim(),
                request.actionsJson()
        );
        return WorkflowDtos.WorkflowResponse.from(definitionRepository.save(entity));
    }

    @Transactional
    public WorkflowDtos.WorkflowResponse createFromPrompt(WorkflowDtos.CreateFromPromptRequest request) {
        AiAnswer answer = languageModel.generate(new AiRequest(
                "把下面的自然语言目标转成可执行工作流，说明触发条件、AI 分析节点和业务动作：" + request.prompt(),
                WorkspaceContext.current(),
                List.of()
        ));
        String name = request.name() == null || request.name().isBlank()
                ? shorten(request.prompt().trim(), 18)
                : request.name().trim();
        String triggerType = request.triggerType() == null || request.triggerType().isBlank()
                ? "MANUAL"
                : request.triggerType().trim().toUpperCase();
        String prompt = request.prompt();
        String action = prompt.matches("(?s).*(任务|待办|跟进).*") ? "创建任务并通知负责人"
                : prompt.matches("(?s).*(通知|提醒|播报|告警).*") ? "通知负责人" : null;
        if (action == null) throw new BusinessException("当前可执行的动作包括创建任务和发送站内通知，请说明目标动作");
        var definition = json.createObjectNode();
        var nodes = definition.putArray("nodes");
        nodes.addObject().put("type", "TRIGGER").put("name", "手动执行").put("config", triggerType);
        nodes.addObject().put("type", "ACTION").put("name", action);
        String actionsJson = definition.toString();
        WorkflowDefinitionEntity entity = new WorkflowDefinitionEntity(
                WorkspaceContext.newId("wf"),
                WorkspaceContext.current(),
                name,
                triggerType,
                actionsJson,
                answer.content(),
                request.prompt().trim()
        );
        return WorkflowDtos.WorkflowResponse.from(definitionRepository.save(entity));
    }

    @Transactional(readOnly = true)
    public WorkflowDtos.WorkflowResponse detail(String workflowId) {
        return WorkflowDtos.WorkflowResponse.from(require(workflowId));
    }

    @Transactional(readOnly = true)
    public List<WorkflowDtos.WorkflowResponse> list() {
        return definitionRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current()).stream()
                .map(WorkflowDtos.WorkflowResponse::from)
                .toList();
    }

    @Transactional
    public WorkflowDtos.WorkflowResponse toggle(String workflowId) {
        WorkflowDefinitionEntity workflow = require(workflowId);
        workflow.toggle();
        return WorkflowDtos.WorkflowResponse.from(definitionRepository.save(workflow));
    }

    @Transactional
    public WorkflowDtos.WorkflowRunResponse run(String workflowId, WorkflowDtos.RunWorkflowRequest request) {
        WorkflowDefinitionEntity workflow = require(workflowId);
        return execute(workflow, request == null ? "{}" : request.inputJson());
    }

    @Transactional
    public WorkflowDtos.WorkflowRunResponse retryRun(String runId) {
        WorkflowRunEntity previous = runRepository.findByIdAndWorkspaceId(runId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("运行记录不存在或无权访问", 404));
        WorkflowDefinitionEntity workflow = require(previous.getWorkflowId());
        if ("SUCCESS".equals(previous.getStatus())) return WorkflowDtos.WorkflowRunResponse.from(previous);
        return execute(workflow, previous.getInputJson());
    }

    @Transactional(readOnly = true)
    public WorkflowDtos.RunHistoryResponse history(String workflowId) {
        require(workflowId);
        List<WorkflowDtos.WorkflowRunResponse> runs = runRepository.findTop20ByWorkflowIdOrderByStartedAtDesc(workflowId).stream()
                .map(WorkflowDtos.WorkflowRunResponse::from)
                .toList();
        return new WorkflowDtos.RunHistoryResponse(runs);
    }

    @Transactional(readOnly = true)
    public WorkflowDtos.RunHistoryResponse recentRuns() {
        List<WorkflowDtos.WorkflowRunResponse> runs = runRepository.findTop20ByWorkspaceIdOrderByStartedAtDesc(WorkspaceContext.current()).stream()
                .map(WorkflowDtos.WorkflowRunResponse::from)
                .toList();
        return new WorkflowDtos.RunHistoryResponse(runs);
    }

    private WorkflowDtos.WorkflowRunResponse execute(WorkflowDefinitionEntity workflow, String inputJson) {
        if (!workflow.isEnabled()) throw new BusinessException("工作流已暂停，请先启用");
        WorkflowRunEntity run = new WorkflowRunEntity(
                WorkspaceContext.newId("run"),
                WorkspaceContext.current(),
                workflow.getId(),
                inputJson == null || inputJson.isBlank() ? "{}" : inputJson
        );
        JsonNode input = parse(run.getInputJson());
        JsonNode nodes = parse(workflow.getActionsJson()).path("nodes");
        boolean createTask = false, notify = false;
        String unsupported = "";
        for (JsonNode node : nodes) {
            if (!"ACTION".equalsIgnoreCase(node.path("type").asText())) continue;
            String name = node.path("name").asText();
            if (name.contains("任务") || name.equals("CREATE_TASK")) createTask = true;
            else if (name.contains("通知") || name.equals("NOTIFY")) notify = true;
            else unsupported = name.isBlank() ? "未命名动作" : name;
        }
        if (input.path("fail").asBoolean() || !unsupported.isEmpty() || !(createTask || notify)) {
            run.fail(input.path("fail").asBoolean() ? "输入要求模拟运行失败" :
                    "没有可执行的业务动作：" + unsupported);
        } else {
            var output = json.createObjectNode();
            if (createTask) {
                String projectId = input.path("projectId").asText("");
                if (projectId.isBlank()) {
                    var existing = projects.listProjects();
                    projectId = existing.isEmpty() ? projects.createProject(new ProjectDtos.CreateProjectRequest(
                            "自动化收件箱", "工作流创建的任务", null, null, null)).id() : existing.get(0).id();
                } else {
                    projects.getProject(projectId);
                }
                String defaultTitle = workflow.getPrompt() == null || workflow.getPrompt().isBlank() ? workflow.getName() : workflow.getPrompt();
                String title = shorten(input.path("title").asText(defaultTitle), 220);
                var task = projects.createTask(projectId, new ProjectDtos.CreateTaskRequest(
                        title, "来自工作流「" + workflow.getName() + "」", input.path("owner").asText("待分配"),
                        TaskPriority.MEDIUM, null, List.of(), false));
                output.put("taskId", task.id()).put("projectId", projectId).put("taskTitle", task.title());
            }
            notificationService.notifyCurrent("工作流执行完成", "「" + workflow.getName() + "」" +
                    (createTask ? "已创建任务" : "已发送通知"), "WORKFLOW", "SUCCESS",
                    createTask ? "TASK" : "WORKFLOW_RUN", createTask ? output.path("taskId").asText() : run.getId());
            run.finish(output.put("status", "SUCCESS").put("notified", true).toString());
        }
        workflow.markRun();
        definitionRepository.save(workflow);
        return WorkflowDtos.WorkflowRunResponse.from(runRepository.save(run));
    }

    private JsonNode parse(String value) {
        try {
            JsonNode parsed = json.readTree(value == null || value.isBlank() ? "{}" : value);
            if (parsed == null || !parsed.isObject()) throw new BusinessException("工作流参数必须是 JSON 对象");
            return parsed;
        }
        catch (com.fasterxml.jackson.core.JsonProcessingException error) { throw new BusinessException("工作流参数必须为 JSON"); }
    }

    private WorkflowDefinitionEntity require(String workflowId) {
        return definitionRepository.findByIdAndWorkspaceId(workflowId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("工作流不存在或无权访问", 404));
    }

    private String shorten(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "…";
    }
}
