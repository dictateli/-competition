package com.heliu.ai.dashboard;

import com.heliu.ai.common.ApiResponse;
import com.heliu.ai.common.WorkspaceContext;
import com.heliu.ai.document.domain.DocumentEntity;
import com.heliu.ai.document.domain.DocumentRepository;
import com.heliu.ai.meeting.domain.MeetingEntity;
import com.heliu.ai.meeting.domain.MeetingRepository;
import com.heliu.ai.notification.service.NotificationService;
import com.heliu.ai.project.domain.ProjectEntity;
import com.heliu.ai.project.domain.ProjectRepository;
import com.heliu.ai.project.domain.TaskEntity;
import com.heliu.ai.project.domain.TaskRepository;
import com.heliu.ai.project.domain.TaskStatus;
import com.heliu.ai.workflow.domain.WorkflowDefinitionRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.List;

@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {
    private final MeetingRepository meetingRepository;
    private final DocumentRepository documentRepository;
    private final TaskRepository taskRepository;
    private final ProjectRepository projectRepository;
    private final WorkflowDefinitionRepository workflowRepository;
    private final com.heliu.ai.workflow.domain.WorkflowRunRepository runs;
    private final NotificationService notificationService;

    public DashboardController(
            MeetingRepository meetingRepository,
            DocumentRepository documentRepository,
            TaskRepository taskRepository,
            ProjectRepository projectRepository,
            WorkflowDefinitionRepository workflowRepository,
            com.heliu.ai.workflow.domain.WorkflowRunRepository runs,
            NotificationService notificationService
    ) {
        this.meetingRepository = meetingRepository;
        this.documentRepository = documentRepository;
        this.taskRepository = taskRepository;
        this.projectRepository = projectRepository;
        this.workflowRepository = workflowRepository;
        this.runs = runs;
        this.notificationService = notificationService;
    }

    @GetMapping
    public ApiResponse<DashboardResponse> dashboard() {
        String workspaceId = WorkspaceContext.current();
        List<TaskEntity> tasks = taskRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        List<MeetingEntity> meetings = meetingRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        List<DocumentEntity> documents = documentRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        List<ProjectEntity> projects = projectRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(workspaceId);
        int workflows = workflowRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(workspaceId).size();
        long automated = runs.countByWorkspaceIdAndStatus(workspaceId, "SUCCESS");
        return ApiResponse.ok(new DashboardResponse(
                "工作概览",
                focusItems(tasks),
                new Metrics(
                        automated,
                        null,
                        null,
                        tasks.size(), meetings.size(), documents.size(), workflows,
                        (int) tasks.stream().filter(t -> t.getStatus() == TaskStatus.DONE).count(),
                        (int) tasks.stream().filter(t -> t.getStatus() != TaskStatus.DONE && t.getDueDate() != null && t.getDueDate().isBefore(java.time.LocalDate.now())).count()
                ),
                projectHealth(projects, tasks),
                signals(tasks, documents),
                schedule(meetings),
                notificationService.unreadCount()
        ));
    }

    @GetMapping("/focus")
    public ApiResponse<List<FocusItem>> focus() {
        return ApiResponse.ok(focusItems(taskRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current())));
    }

    @GetMapping("/signals")
    public ApiResponse<List<Signal>> signals() {
        return ApiResponse.ok(signals(
                taskRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current()),
                documentRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current())
        ));
    }

    private List<FocusItem> focusItems(List<TaskEntity> tasks) {
        List<FocusItem> items = tasks.stream()
                .filter(task -> task.getStatus() != TaskStatus.DONE)
                .sorted(Comparator.comparingInt(TaskEntity::getRiskScore).reversed())
                .limit(3)
                .map(task -> new FocusItem(
                        String.format("%02d", tasks.indexOf(task) + 1),
                        task.getTitle(),
                        (task.getDescription() == null || task.getDescription().isBlank() ? "等待补充执行上下文" : task.getDescription())
                                + " · 负责人 " + task.getOwner(),
                        task.getDueDate() == null ? "尽快" : task.getDueDate().toString()
                ))
                .toList();
        return items;
    }

    private ProjectHealth projectHealth(List<ProjectEntity> projects, List<TaskEntity> tasks) {
        if (!projects.isEmpty()) {
            ProjectEntity project = projects.get(0);
            List<TaskEntity> projectTasks = tasks.stream().filter(task -> task.getProjectId().equals(project.getId())).toList();
            int score = projectTasks.isEmpty() ? 0 : (int) Math.round(100.0 * projectTasks.stream().filter(t -> t.getStatus() == TaskStatus.DONE).count() / projectTasks.size());
            return new ProjectHealth(
                    score, project.getName(),
                    "任务完成率",
                    (int) projectTasks.stream().filter(task -> task.isMilestone() && task.getStatus() == TaskStatus.DONE).count(),
                    (int) projectTasks.stream().filter(TaskEntity::isMilestone).count()
            );
        }
        return null;
    }

    private List<Signal> signals(List<TaskEntity> tasks, List<DocumentEntity> documents) {
        List<Signal> signals = tasks.stream()
                .filter(task -> task.getStatus() != TaskStatus.DONE && task.getRiskScore() >= 40)
                .sorted(Comparator.comparingInt(TaskEntity::getRiskScore).reversed())
                .limit(2)
                .map(task -> new Signal("RISK", task.getTitle(), "风险评分 " + task.getRiskScore() + "，建议优先处理并同步负责人。", "HIGH"))
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        if (!documents.isEmpty()) {
            signals.add(new Signal("DOCUMENT", "知识库新增 " + documents.size() + " 份可检索资料", "AI 已建立摘要、风险与引用索引，可直接发起跨文档问答。", "INFO"));
        }
        if (signals.isEmpty()) {
            signals.add(new Signal("INFO", "工作流运行正常", "未发现高风险任务，AI 会继续监测会议、文档和项目变化。", "INFO"));
        }
        return signals;
    }

    private List<ScheduleItem> schedule(List<MeetingEntity> meetings) {
        return meetings.stream().limit(4)
                .map(meeting -> new ScheduleItem(
                        "已同步", meeting.getTitle(),
                        meeting.getStatus().name() + " · 会议工作台",
                        meeting.getSummary() == null ? "等待生成纪要" : "AI 纪要已生成"
                ))
                .toList();
    }

    public record DashboardResponse(
            String greeting,
            List<FocusItem> focus,
            Metrics metrics,
            ProjectHealth projectHealth,
            List<Signal> signals,
            List<ScheduleItem> schedule,
            long unreadNotifications
    ) {}
    public record FocusItem(String index, String title, String reason, String time) {}
    public record Metrics(long automatedItems, String savedHours, Integer onTimeRate, int tasks, int meetings, int documents, int workflows, int completedTasks, int overdueTasks) {}
    public record ProjectHealth(int score, String projectName, String note, int completedMilestones, int totalMilestones) {}
    public record Signal(String type, String title, String text, String level) {}
    public record ScheduleItem(String time, String title, String meta, String tag) {}
}
