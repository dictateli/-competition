package com.heliu.ai.meeting.api;

import com.heliu.ai.common.ApiResponse;
import com.heliu.ai.common.BusinessException;
import com.heliu.ai.common.WorkspaceContext;
import com.heliu.ai.meeting.domain.MeetingRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.io.IOException;
import java.util.List;
import com.heliu.ai.meeting.service.MeetingService;
import com.heliu.ai.meeting.service.RecordingTranscriber;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/meetings/{meetingId}/recording")
public class MeetingRecordingController {
    private final MeetingRepository meetings;
    private final Path directory;
    private final MeetingService meetingService;
    private final RecordingTranscriber transcriber;

    public MeetingRecordingController(MeetingRepository meetings, MeetingService meetingService, RecordingTranscriber transcriber,
            @Value("${heliu.recordings.directory:./data/meeting-audio}") String directory) {
        this.meetings = meetings;
        this.meetingService = meetingService;
        this.transcriber = transcriber;
        this.directory = Path.of(directory);
    }

    private Path recording(String meetingId) {
        var meeting = meetings.findByIdAndWorkspaceId(meetingId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("会议不存在或无权访问", 404));
        // Only server-generated meeting IDs can be used as filenames.
        if (!meeting.getId().matches("[A-Za-z0-9_-]{1,64}")) throw new BusinessException("无效的会议编号");
        return directory.resolve(meeting.getId());
    }

    @PostMapping(value = "/transcript", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ApiResponse<List<MeetingDtos.TranscriptResponse>> transcribe(@PathVariable String meetingId,
            jakarta.servlet.http.HttpServletRequest request) throws IOException {
        if (!Files.isRegularFile(recording(meetingId))) throw new BusinessException("请先保存会议原声", 404);
        var rows = transcriber.transcribe(request.getInputStream());
        return ApiResponse.ok(meetingService.saveRecordingTranscript(meetingId, rows));
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Boolean>> status(@PathVariable String meetingId) {
        return ApiResponse.ok(Map.of("available", Files.isRegularFile(recording(meetingId))));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Boolean>> save(@PathVariable String meetingId,
            @RequestParam("file") MultipartFile file) throws IOException {
        Path target = recording(meetingId);
        if (file.isEmpty()) throw new BusinessException("录音为空");
        if (file.getSize() > 50L * 1024 * 1024) throw new BusinessException("录音超过 50 MB", 413);
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, "upload-", ".tmp");
        try {
            try (var input = file.getInputStream()) {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
            }
            mediaType(temporary);
            try {
                Files.createLink(target, temporary);
            } catch (FileAlreadyExistsException e) {
                if (Files.mismatch(target, temporary) != -1)
                    throw new BusinessException("该会议已有原声", 409);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        return ApiResponse.ok(Map.of("available", true));
    }

    @GetMapping
    public ResponseEntity<FileSystemResource> download(@PathVariable String meetingId) throws IOException {
        Path target = recording(meetingId);
        if (!Files.isRegularFile(target)) throw new BusinessException("本场会议暂无原声", 404);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(mediaType(target)))
                .body(new FileSystemResource(target));
    }

    private static String mediaType(Path path) throws IOException {
        byte[] header;
        try (var input = Files.newInputStream(path)) { header = input.readNBytes(12); }
        if (header.length == 12) {
            String tag = new String(header, StandardCharsets.ISO_8859_1);
            if (header[0] == 0x1a && header[1] == 0x45 && header[2] == (byte) 0xdf && header[3] == (byte) 0xa3) return "audio/webm";
            if (tag.startsWith("OggS")) return "audio/ogg";
            if (tag.startsWith("RIFF") && tag.endsWith("WAVE")) return "audio/wav";
            if (tag.substring(4, 8).equals("ftyp")) return "audio/mp4";
        }
        throw new BusinessException("支持 WebM、Ogg、WAV 和 M4A 录音", 415);
    }
}
