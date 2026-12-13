package com.heliu.ai.document.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.heliu.ai.ai.api.AiAnswer;
import com.heliu.ai.ai.api.AiRequest;
import com.heliu.ai.ai.api.LargeLanguageModel;
import com.heliu.ai.ai.api.RetrievalService;
import com.heliu.ai.ai.rag.HaikuRagClient;
import com.heliu.ai.common.BusinessException;
import com.heliu.ai.common.WorkspaceContext;
import com.heliu.ai.document.api.DocumentDtos;
import com.heliu.ai.document.domain.DocumentEntity;
import com.heliu.ai.document.domain.DocumentRepository;
import com.heliu.ai.notification.service.NotificationService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.sax.BodyContentHandler;
import org.xml.sax.SAXException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class DocumentService {
    private final DocumentRepository documentRepository;
    private final LargeLanguageModel languageModel;
    private final RetrievalService retrievalService;
    private final HaikuRagClient ragClient;
    private final NotificationService notificationService;
    private final ObjectMapper objectMapper;

    public DocumentService(
            DocumentRepository documentRepository,
            LargeLanguageModel languageModel,
            RetrievalService retrievalService,
            HaikuRagClient ragClient,
            NotificationService notificationService,
            ObjectMapper objectMapper
    ) {
        this.documentRepository = documentRepository;
        this.languageModel = languageModel;
        this.retrievalService = retrievalService;
        this.ragClient = ragClient;
        this.notificationService = notificationService;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public DocumentDtos.DocumentResponse upload(MultipartFile file) {
        if (file == null || file.isEmpty()) throw new BusinessException("请选择需要分析的文档");
        String name = file.getOriginalFilename() == null ? "未命名文档" : file.getOriginalFilename();
        String text = extractText(file, name);
        if (text == null || text.isBlank()) throw new BusinessException("文档没有可分析的正文");
        DocumentEntity entity = new DocumentEntity(
                WorkspaceContext.newId("doc"),
                WorkspaceContext.current(),
                name,
                file.getContentType(),
                file.getSize(),
                text
        );
        AiAnswer analysis = languageModel.generate(new AiRequest(
                "请只根据以下正文概括文档内容，保留原始数字，不补充推测。\n" + text,
                WorkspaceContext.current(),
                List.of(entity.getId())
        ));
        String summary = analysis.model() != null && analysis.model().startsWith("demo") ? shorten(text.strip(), 240) : analysis.content();
        entity.ready(summary, objectMapper.valueToTree(DocumentEvidence.risks(text)).toString());
        DocumentEntity saved = documentRepository.save(entity);
        if (ragClient.enabled()) {
            ragClient.ingest(
                    WorkspaceContext.current(),
                    saved.getId(),
                    saved.getName(),
                    file,
                    text
            );
        }
        notificationService.notifyCurrent(
                "文档分析完成",
                "《" + saved.getName() + "》已完成摘要、风险识别与知识索引。",
                "DOCUMENT",
                "SUCCESS",
                "DOCUMENT",
                saved.getId()
        );
        return DocumentDtos.DocumentResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<DocumentDtos.DocumentResponse> list() {
        return documentRepository.findAllByWorkspaceIdOrderByCreatedAtDesc(WorkspaceContext.current()).stream()
                .map(DocumentDtos.DocumentResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public DocumentDtos.DocumentDetailResponse detail(String documentId) {
        return DocumentDtos.DocumentDetailResponse.from(requireDocument(documentId));
    }

    @Transactional(readOnly = true)
    public DocumentDtos.DocumentAnalysisResponse analysis(String documentId) {
        return analysisOf(requireDocument(documentId));
    }

    @Transactional(readOnly = true)
    public DocumentDtos.DocumentCompareResponse compare(List<String> documentIds) {
        var ids = new LinkedHashSet<>(documentIds == null ? List.<String>of() : documentIds);
        if (ids.size() < 2) throw new BusinessException("请至少选择两份不同的文档");
        var found = documentRepository.findAllByWorkspaceIdAndIdIn(WorkspaceContext.current(), List.copyOf(ids)).stream()
                .collect(java.util.stream.Collectors.toMap(DocumentEntity::getId, d -> d));
        if (!found.keySet().containsAll(ids)) throw new BusinessException("所选文档不存在或无权访问", 404);
        var documents = ids.stream().map(found::get).toList();
        var analyses = documents.stream().map(this::analysisOf).toList();
        var passages = documents.stream().map(d -> DocumentEvidence.passages(d.getExtractedText())).toList();
        var common = new LinkedHashSet<>(passages.get(0));
        passages.forEach(common::retainAll);
        var commonThemes = common.stream().limit(8).toList();
        var differences = new ArrayList<String>();
        for (int i = 0; i < documents.size(); i++) {
            String name = documents.get(i).getName();
            passages.get(i).stream().filter(p -> !common.contains(p)).limit(5)
                    .forEach(p -> differences.add(name + "：" + p));
        }
        return new DocumentDtos.DocumentCompareResponse(analyses, commonThemes, differences);
    }

    @Transactional
    public void delete(String documentId) {
        DocumentEntity document = requireDocument(documentId);
        documentRepository.delete(document);
        ragClient.delete(document.getWorkspaceId(), document.getId());
    }

    @Transactional(readOnly = true)
    public DocumentDtos.AskResponse ask(String documentId, String question) {
        if (question == null || question.isBlank()) throw new BusinessException("问题不能为空");
        DocumentEntity document = requireDocument(documentId);
        var fact = DocumentFactAnswer.find(document, question.trim());
        if (fact.isPresent()) return DocumentDtos.AskResponse.from(fact.get());
        AiAnswer answer = retrievalService.answer(new AiRequest(question.trim(), WorkspaceContext.current(), List.of(document.getId())));
        return DocumentDtos.AskResponse.from(answer);
    }

    private DocumentEntity requireDocument(String documentId) {
        return documentRepository.findByIdAndWorkspaceId(documentId, WorkspaceContext.current())
                .orElseThrow(() -> new BusinessException("文档不存在或无权访问", 404));
    }

    private DocumentDtos.DocumentAnalysisResponse analysisOf(DocumentEntity document) {
        List<String> keyData = extractKeyData(document.getExtractedText());
        List<DocumentDtos.RiskItem> risks = DocumentEvidence.risks(document.getExtractedText());
        List<String> actions = risks.isEmpty() ? List.of() : List.of("核对标出的原文，并确认是否需要跟进");
        String summary = document.getSummary();
        if (summary != null && summary.startsWith("识别到 2 个关键风险：设计资源冲突可能影响关键路径 3 天")) {
            summary = shorten(document.getExtractedText(), 240);
        }
        return new DocumentDtos.DocumentAnalysisResponse(
                document.getId(), document.getName(), summary, keyData, risks, actions
        );
    }

    private List<String> extractKeyData(String text) {
        if (text == null || text.isBlank()) return List.of();
        Set<String> values = new LinkedHashSet<>();
        for (String sentence : text.split("[。！？\\n]")) {
            String normalized = sentence.replaceAll("\\s+", " ").trim();
            if (normalized.matches(".*\\d.*") && normalized.length() >= 6) {
                values.add(normalized.length() > 80 ? normalized.substring(0, 80) + "…" : normalized);
            }
            if (values.size() >= 4) break;
        }
        return new ArrayList<>(values);
    }

    private String shorten(String text, int maxLength) {
        if (text == null || text.isBlank()) return "暂无摘要";
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "…";
    }

    private String extractText(MultipartFile file, String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        try {
            if (lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".csv") || lower.endsWith(".json")) {
                return new String(file.getBytes(), StandardCharsets.UTF_8);
            }
            // 二进制文档（PDF/Word/Excel/PPT 等）交给 Apache Tika 真实解析。
            BodyContentHandler handler = new BodyContentHandler(-1);
            Metadata metadata = new Metadata();
            AutoDetectParser parser = new AutoDetectParser();
            ParseContext context = new ParseContext();
            parser.parse(file.getInputStream(), handler, metadata, context);
            String text = handler.toString();
            if (text == null || text.isBlank()) {
                throw new BusinessException("未能从文档中提取到文本内容，可能是扫描件或纯图片文档");
            }
            return text;
        } catch (IOException exception) {
            throw new BusinessException("文档读取失败: " + exception.getMessage());
        } catch (TikaException | SAXException exception) {
            throw new BusinessException("文档解析失败: " + exception.getMessage());
        }
    }
}

