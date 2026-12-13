package com.heliu.ai.meeting.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.heliu.ai.common.BusinessException;
import com.heliu.ai.meeting.api.MeetingDtos.TranscriptResponse;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.SpeakerModel;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipInputStream;

/** Offline Mandarin transcription. Speaker centroids live only for the current recording. */
@Service
public class RecordingTranscriber {
    // Vosk returns UTF-8 JSON through JNA, including on Chinese Windows.
    static { System.setProperty("jna.encoding", "UTF-8"); }
    private static final double SAME_SPEAKER_COSINE = 0.70;
    private final ObjectMapper json;
    private Path directory;
    private Model words;
    private SpeakerModel speakers;

    public RecordingTranscriber(ObjectMapper json) { this.json = json; }

    private Path extract(String name) throws IOException {
        try (var input = getClass().getResourceAsStream("/speech/" + name + ".zip")) {
            if (input == null) throw new IOException("缺少本地语音模型 " + name);
            try (var zip = new ZipInputStream(new BufferedInputStream(input))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    Path target = directory.resolve(entry.getName()).normalize();
                    if (!target.startsWith(directory)) throw new IOException("模型路径无效");
                    if (entry.isDirectory()) Files.createDirectories(target);
                    else {
                        Files.createDirectories(target.getParent());
                        Files.copy(zip, target, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
        return directory.resolve(name);
    }

    public synchronized List<TranscriptResponse> transcribe(InputStream input) throws IOException {
        if (directory == null) directory = Files.createTempDirectory("heliu-speech-");
        if (words == null) words = new Model(extract("vosk-model-small-cn-0.22").toString());
        if (speakers == null) speakers = new SpeakerModel(extract("vosk-model-spk-0.4").toString());
        var segments = new ArrayList<TranscriptResponse>();
        var voices = new ArrayList<double[]>();
        try (var recognizer = new Recognizer(words, 16000, speakers)) {
            recognizer.setWords(true);
            byte[] frame = new byte[8000];
            long bytes = 0;
            for (int size; (size = input.readNBytes(frame, 0, frame.length)) > 0;) {
                bytes += size;
                if (bytes > 16000L * 2 * 7200) throw new BusinessException("单次转写支持两小时内的录音", 413);
                if ((size & 1) != 0) throw new BusinessException("录音采样数据不完整");
                if (recognizer.acceptWaveForm(frame, size)) add(json.readTree(recognizer.getResult()), voices, segments);
            }
            add(json.readTree(recognizer.getFinalResult()), voices, segments);
        }
        if (segments.isEmpty()) throw new BusinessException("未识别到清晰的普通话发言，原声已保留");
        return segments;
    }

    private void add(JsonNode utterance, List<double[]> voices, List<TranscriptResponse> segments) {
        JsonNode tokens = utterance.path("result");
        if (tokens.isEmpty() || utterance.path("text").asText().isBlank()) return;
        String speaker = "待确认";
        JsonNode embedding = utterance.path("spk");
        if (embedding.isArray() && !embedding.isEmpty()) {
            double[] vector = new double[embedding.size()];
            for (int i = 0; i < vector.length; i++) vector[i] = embedding.get(i).asDouble();
            normalize(vector);
            double best = SAME_SPEAKER_COSINE;
            int match = -1;
            for (int i = 0; i < voices.size(); i++) {
                double similarity = 0;
                for (int j = 0; j < vector.length; j++) similarity += vector[j] * voices.get(i)[j];
                if (similarity > best) { best = similarity; match = i; }
            }
            if (match < 0) { match = voices.size(); voices.add(vector); }
            else {
                double[] center = voices.get(match);
                for (int i = 0; i < vector.length; i++) center[i] = 0.8 * center[i] + 0.2 * vector[i];
                normalize(center);
            }
            speaker = "发言人 " + (match + 1);
        }
        double confidence = 0;
        for (var token : tokens) confidence += token.path("conf").asDouble();
        segments.add(new TranscriptResponse(speaker, Math.round(tokens.get(0).path("start").asDouble() * 1000),
                Math.round(tokens.get(tokens.size()-1).path("end").asDouble() * 1000),
                utterance.path("text").asText().trim(), confidence / tokens.size()));
    }

    private void normalize(double[] vector) {
        double norm = Math.sqrt(Arrays.stream(vector).map(x -> x*x).sum());
        if (norm > 0) for (int i = 0; i < vector.length; i++) vector[i] /= norm;
    }

    @PreDestroy
    public synchronized void close() throws IOException {
        if (speakers != null) speakers.close();
        if (words != null) words.close();
        if (directory != null) try (var files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
        }
    }
}
