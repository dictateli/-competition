package com.heliu.ai.meeting.service;

import com.heliu.ai.ai.api.AiAnswer;
import com.heliu.ai.ai.api.AiRequest;
import com.heliu.ai.ai.api.LargeLanguageModel;
import com.heliu.ai.common.BusinessException;
import com.heliu.ai.common.WorkspaceContext;
import com.heliu.ai.meeting.api.MeetingDtos;
import com.heliu.ai.meeting.domain.*;
import com.heliu.ai.notification.service.NotificationService;
import com.heliu.ai.project.api.ProjectDtos;
import com.heliu.ai.project.domain.TaskPriority;
import com.heliu.ai.project.service.ProjectService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class MeetingService {
    private final MeetingRepository meetingRepository;
    private final TranscriptSegmentRepository segmentRepository;
    private final ActionItemRepository actionItemRepository;
    private final ActionTaskLinkRepository actionTaskLinkRepository;
    private final LargeLanguageModel languageModel;
    private final ProjectService projectService;
    private final NotificationService notificationService;

    public MeetingService(
            MeetingRepository meetingRepository,
            TranscriptSegmentRepository segmentRepository,
            ActionItemRepository actionItemRepository,
            ActionTaskLinkRepository actionTaskLinkRepository,
            LargeLanguageModel languageModel,
            ProjectService projectService,
            NotificationService notificationService
    ) {
        this.meetingRepository = meetingRepository;
        this.segmentRepository = segmentRepository;
        this.actionItemRepository = actionItemRepository;
        this.actionTaskLinkRepository = actionTaskLinkRepository;
        this.languageModel = languageModel;
        this.projectService = projectService;
        this.notificationService = notificationService;
    }

    @Transactional
    public MeetingDtos.MeetingResponse create(String title) {
        MeetingEntity entity = new MeetingEntity(WorkspaceContext.newId("mtg"), WorkspaceContext.current(), title.trim());
        return MeetingDtos.MeetingResponse.from(meetingRepository.save(entity));
    }

    @Transactional(readOnly = true)
    public List<MeetingDtos.MeetingResponse> list() {
        return meetingRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current()).stream()
                .map(MeetingDtos.MeetingResponse::from)
                .toList();
    }

    @Transactional
    public MeetingDtos.TranscriptResponse appendSegment(String meetingId, String speaker, String content, long startMs, long endMs, double confidence) {
        MeetingEntity meeting = meetingRepository.lockForConversion(meetingId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("会议不存在或无权访问", 404));
        TranscriptSegmentEntity segment = segmentRepository.save(new TranscriptSegmentEntity(meetingId, speaker.trim(), startMs, endMs, content.trim(), confidence));
        meeting.appendTranscript(speaker.trim() + ": " + content.trim());
        meetingRepository.save(meeting);
        return MeetingDtos.TranscriptResponse.from(segment);
    }

    @Transactional
    public List<MeetingDtos.TranscriptResponse> saveRecordingTranscript(String meetingId, List<MeetingDtos.TranscriptResponse> rows) {
        MeetingEntity meeting = meetingRepository.lockForConversion(meetingId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("会议不存在或无权访问", 404));
        var previous = segmentRepository.findAllByMeetingIdOrderByStartMsAsc(meetingId);
        if (previous.stream().anyMatch(row -> !List.of("我", "待区分").contains(row.getSpeaker())))
            return previous.stream().map(MeetingDtos.TranscriptResponse::from).toList();
        if (meeting.getStatus() == MeetingStatus.FINISHED) throw new BusinessException("已生成纪要的会议不能覆盖转写", 409);
        segmentRepository.deleteAll(previous);
        meeting.clearTranscript();
        for (var row : rows) {
            segmentRepository.save(new TranscriptSegmentEntity(meetingId, row.speaker(), row.startMs(), row.endMs(), row.content(), row.confidence()));
            meeting.appendTranscript(row.speaker() + ": " + row.content());
        }
        return rows;
    }

    @Transactional
    public MeetingDtos.MeetingMinutesResponse finish(String meetingId) {
        MeetingEntity meeting = meetingRepository.lockForConversion(meetingId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("会议不存在或无权访问", 404));
        String transcript = meeting.getTranscriptText() == null ? "" : meeting.getTranscriptText();
        if (transcript.isBlank()) throw new BusinessException("会议还没有转写内容");
        AiAnswer answer = languageModel.generate(new AiRequest(
                "请总结会议并提取决策与风险。会议标题：" + meeting.getTitle() + "\n会议内容：\n" + transcript,
                WorkspaceContext.current(),
                List.of(meetingId)
        ));
        meeting.complete(answer.content());
        meetingRepository.save(meeting);
        ensureActionItems(meetingId, transcript);
        notificationService.notifyCurrent(
                "会议纪要已生成",
                "《" + meeting.getTitle() + "》已生成摘要、决策与行动项，可一键写入项目看板。",
                "MEETING",
                "INFO",
                "MEETING",
                meetingId
        );
        return minutes(meetingId);
    }

    @Transactional(readOnly = true)
    public MeetingDtos.MeetingMinutesResponse minutes(String meetingId) {
        MeetingEntity meeting = requireMeeting(meetingId);
        List<MeetingDtos.TranscriptResponse> transcript = segmentRepository.findAllByMeetingIdOrderByStartMsAsc(meetingId).stream()
                .map(MeetingDtos.TranscriptResponse::from)
                .toList();
        Map<String, String> links = actionTaskLinkRepository.findAllByMeetingIdAndWorkspaceId(meetingId, WorkspaceContext.current()).stream()
                .collect(Collectors.toMap(ActionTaskLinkEntity::getActionId, ActionTaskLinkEntity::getTaskId, (left, right) -> left));
        List<MeetingDtos.ActionItemResponse> actions = actionItemRepository.findAllByMeetingIdOrderByCreatedAtAsc(meetingId).stream()
                .map(action -> MeetingDtos.ActionItemResponse.from(action, links.get(action.getId())))
                .toList();
        return new MeetingDtos.MeetingMinutesResponse(meeting.getId(), meeting.getTitle(), meeting.getStatus().name(), meeting.getSummary(), transcript, actions);
    }

    @Transactional
    public List<ProjectDtos.TaskResponse> convertActions(String meetingId, String projectId) {
        return convertSelection(meetingId, projectId, null).tasks();
    }

    @Transactional
    public MeetingDtos.ConversionResult convertSelection(String meetingId, String projectId, List<String> actionIds) {
        String workspace = WorkspaceContext.current();
        MeetingEntity meeting = meetingRepository.lockForConversion(meetingId, workspace)
                .orElseThrow(() -> new BusinessException("会议不存在或无权访问", 404));
        var actions = actionItemRepository.findAllByMeetingIdOrderByCreatedAtAsc(meetingId);
        var selected = actionIds == null ? null : new HashSet<>(actionIds);
        if (selected != null && !actions.stream().map(ActionItemEntity::getId).collect(Collectors.toSet()).containsAll(selected)) {
            throw new BusinessException("行动项不存在或不属于本场会议", 404);
        }
        var links = actionTaskLinkRepository.findAllByMeetingIdAndWorkspaceId(meetingId, workspace).stream()
                .collect(Collectors.toMap(ActionTaskLinkEntity::getActionId, ActionTaskLinkEntity::getTaskId));
        List<ProjectDtos.TaskResponse> tasks = new ArrayList<>();
        int created = 0;
        String target = normalizeProjectId(projectId);
        for (var action : actions) {
            if (selected != null && !selected.contains(action.getId())) continue;
            String linked = links.get(action.getId());
            if (linked != null) {
                tasks.add(projectService.getTask(linked));
                continue;
            }
            if (created == 0) projectService.ensureProject(target, "星海计划");
            var task = createTaskForAction(meeting, action, target);
            links.put(action.getId(), task.id());
            tasks.add(task);
            created++;
        }
        if (created > 0) {
            notificationService.notifyCurrent("会议行动项已写入项目",
                    "《" + meeting.getTitle() + "》本次新增 " + created + " 项任务。",
                    "PROJECT", "SUCCESS", "MEETING", meetingId);
        }
        var items = actions.stream().map(a -> MeetingDtos.ActionItemResponse.from(a, links.get(a.getId()))).toList();
        return new MeetingDtos.ConversionResult(tasks, created, tasks.size() - created, items);
    }

    @Transactional(readOnly = true)
    public List<ProjectDtos.TaskResponse> linkedTasks(String meetingId) {
        requireMeeting(meetingId);
        return actionTaskLinkRepository.findAllByMeetingIdAndWorkspaceId(meetingId, WorkspaceContext.current()).stream()
                .map(link -> projectService.getTask(link.getTaskId())).toList();
    }

    @Transactional
    public ProjectDtos.TaskResponse convertAction(String meetingId, String actionId, String projectId) {
        return convertSelection(meetingId, projectId, List.of(actionId)).tasks().get(0);
    }

    @Transactional
    public MeetingDtos.ActionItemResponse changeActionStatus(String actionId, ActionStatus status) {
        if (status == null) throw new BusinessException("行动项状态不能为空");
        ActionItemEntity action = requireActionItem(actionId);
        action.changeStatus(status);
        ActionItemEntity saved = actionItemRepository.save(action);
        String taskId = actionTaskLinkRepository.findByActionIdAndWorkspaceId(actionId, WorkspaceContext.current())
                .map(ActionTaskLinkEntity::getTaskId)
                .orElse(null);
        return MeetingDtos.ActionItemResponse.from(saved, taskId);
    }

    private ProjectDtos.TaskResponse createTaskForAction(MeetingEntity meeting, ActionItemEntity action, String projectId) {
        ProjectDtos.TaskResponse task = projectService.createTask(projectId, new ProjectDtos.CreateTaskRequest(
                action.getTitle(),
                "由会议《" + meeting.getTitle() + "》行动项自动创建，等待确认执行细节。",
                action.getOwner(),
                priorityFor(action.getDueDate()),
                action.getDueDate(),
                List.of(),
                false
        ));
        actionTaskLinkRepository.save(new ActionTaskLinkEntity(
                WorkspaceContext.newId("link"),
                WorkspaceContext.current(),
                meeting.getId(),
                action.getId(),
                projectId,
                task.id()
        ));
        return task;
    }

    private TaskPriority priorityFor(LocalDate dueDate) {
        if (dueDate == null) return TaskPriority.MEDIUM;
        long days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), dueDate);
        if (days <= 0) return TaskPriority.URGENT;
        if (days <= 3) return TaskPriority.HIGH;
        return TaskPriority.MEDIUM;
    }

    private String normalizeProjectId(String projectId) {
        return projectId == null || projectId.isBlank() ? "project-xinghai" : projectId.trim();
    }

    private MeetingEntity requireMeeting(String meetingId) {
        return meetingRepository.findByIdAndWorkspaceId(meetingId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("会议不存在或无权访问", 404));
    }

    private ActionItemEntity requireActionItem(String actionId) {
        List<String> meetingIds = meetingRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current()).stream()
                .map(MeetingEntity::getId)
                .toList();
        if (meetingIds.isEmpty()) throw new BusinessException("行动项不存在或无权访问", 404);
        return actionItemRepository.findAllByMeetingIdInOrderByCreatedAtAsc(meetingIds).stream()
                .filter(action -> action.getId().equals(actionId))
                .findFirst()
                .orElseThrow(() -> new BusinessException("行动项不存在或无权访问", 404));
    }

    private void ensureActionItems(String meetingId, String transcript) {
        if (!actionItemRepository.findAllByMeetingIdOrderByCreatedAtAsc(meetingId).isEmpty()) return;
        List<ActionCandidate> candidates = new ArrayList<>();
        if (transcript.contains("数据导出")) candidates.add(new ActionCandidate("整理数据导出需求清单", "周可", LocalDate.now().plusDays(1)));
        if (transcript.contains("资源") || transcript.contains("排期")) candidates.add(new ActionCandidate("评估设计与研发资源影响", "陈默", LocalDate.now().plusDays(2)));
        if (transcript.contains("客户") || transcript.contains("续约")) candidates.add(new ActionCandidate("补充客户续约所需 ROI 数据", "李慧", LocalDate.now()));
        if (candidates.isEmpty()) candidates.add(new ActionCandidate("同步会议结论并确认下一步", "林然", LocalDate.now().plusDays(1)));
        candidates.forEach(item -> actionItemRepository.save(new ActionItemEntity(
                WorkspaceContext.newId("act"), meetingId, item.title, item.owner, item.dueDate
        )));
    }

    private record ActionCandidate(String title, String owner, LocalDate dueDate) {}
}
