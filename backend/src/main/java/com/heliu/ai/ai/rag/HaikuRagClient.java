package com.heliu.ai.ai.rag;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.heliu.ai.ai.api.AiCitation;
import com.heliu.ai.ai.api.AiRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class HaikuRagClient {
    private static final Logger log = LoggerFactory.getLogger(HaikuRagClient.class);

    private final boolean enabled;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final HttpClient httpClient;

    public HaikuRagClient(
            ObjectMapper objectMapper,
            @Value("${heliu.rag.enabled:false}") boolean enabled,
            @Value("${heliu.rag.base-url:http://localhost:8000}") String baseUrl,
            @Value("${heliu.rag.api-key:}") String apiKey
    ) {
        this.objectMapper = objectMapper;
        this.enabled = enabled;
        this.baseUrl = baseUrl == null || baseUrl.isBlank()
                ? "http://localhost:8000"
                : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    public boolean enabled() {
        return enabled;
    }

    public AnswerResponse answer(AiRequest request) throws IOException, InterruptedException {
        if (!enabled) {
            throw new IllegalStateException("RAG sidecar 未启用");
        }
        Map<String, Object> body = Map.of(
                "workspace", request.workspaceId(),
                "question", request.prompt(),
                "document_ids", request.contextIds()
        );
        HttpRequest.Builder httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/ask"))
                .timeout(Duration.ofSeconds(180))
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .POST(HttpRequest.BodyPublishers.ofByteArray(objectMapper.writeValueAsBytes(body)));
        authorize(httpRequest);
        HttpResponse<String> response = httpClient.send(
                httpRequest.build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("RAG ask HTTP " + response.statusCode());
        }
        JsonNode root = objectMapper.readTree(response.body());
        List<AiCitation> citations = new ArrayList<>();
        for (JsonNode item : root.path("citations")) {
            citations.add(new AiCitation(
                    item.path("source_id").asText(),
                    item.path("source_name").asText("未命名文档"),
                    item.path("location").asText("正文片段"),
                    item.path("score").asDouble(0.0)
            ));
        }
        return new AnswerResponse(
                root.path("answer").asText(),
                root.path("model").asText("haiku.rag"),
                citations
        );
    }

    public void ingest(String workspace, String documentId, String title, MultipartFile file, String text) {
        if (!enabled) return;
        try {
            byte[] bytes = file.getBytes();
            String boundary = "----heliu-" + UUID.randomUUID();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            writeFilePart(
                    body,
                    boundary,
                    "file",
                    file.getOriginalFilename() == null ? documentId : file.getOriginalFilename(),
                    file.getContentType() == null ? MediaType.APPLICATION_OCTET_STREAM_VALUE : file.getContentType(),
                    bytes
            );
            writeTextPart(body, boundary, "workspace", workspace);
            writeTextPart(body, boundary, "doc_id", documentId);
            writeTextPart(body, boundary, "title", title);
            if (StringUtils.hasText(text)) writeTextPart(body, boundary, "text", text);
            body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            HttpRequest.Builder request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/ingest"))
                    .timeout(Duration.ofSeconds(620))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
            authorize(request);
            HttpResponse<Void> response = httpClient.send(
                    request.build(),
                    HttpResponse.BodyHandlers.discarding()
            );
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("RAG ingest HTTP " + response.statusCode());
            }
        } catch (IOException exception) {
            log.warn("读取文档失败，未写入 RAG：{}", exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("RAG 文档索引被中断");
        } catch (Exception exception) {
            log.warn("RAG 文档索引失败，Java 文档分析结果仍然可用：{}", exception.getMessage());
        }
    }

    public void delete(String workspace, String documentId) {
        if (!enabled) return;
        try {
            String encodedWorkspace = java.net.URLEncoder.encode(
                    workspace,
                    StandardCharsets.UTF_8
            );
            String encodedDocumentId = java.net.URLEncoder.encode(
                    documentId,
                    StandardCharsets.UTF_8
            );
            HttpRequest.Builder request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/documents/" + encodedDocumentId
                            + "?workspace=" + encodedWorkspace))
                    .timeout(Duration.ofSeconds(30))
                    .DELETE();
            authorize(request);
            int status = httpClient.send(
                    request.build(),
                    HttpResponse.BodyHandlers.discarding()
            ).statusCode();
            if (status < 200 || status >= 300) {
                throw new IOException("RAG delete HTTP " + status);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            log.warn("RAG 文档删除被中断");
        } catch (Exception exception) {
            log.warn("RAG 文档删除失败，Java 文档已删除：{}", exception.getMessage());
        }
    }

    private void authorize(HttpRequest.Builder request) {
        if (StringUtils.hasText(apiKey)) {
            request.header("Authorization", "Bearer " + apiKey);
        }
    }

    private void writeTextPart(
            ByteArrayOutputStream body,
            String boundary,
            String name,
            String value
    ) throws IOException {
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n")
                .getBytes(StandardCharsets.UTF_8));
        body.write((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
        body.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private void writeFilePart(
            ByteArrayOutputStream body,
            String boundary,
            String name,
            String filename,
            String contentType,
            byte[] content
    ) throws IOException {
        String safeFilename = filename.replace("\\", "_").replace("\"", "_")
                .replace("\r", "").replace("\n", "");
        body.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Disposition: form-data; name=\"" + name + "\"; filename=\""
                + safeFilename + "\"\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    public record AnswerResponse(String content, String model, List<AiCitation> citations) {}
}
