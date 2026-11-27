package com.heliu.ai.ai.rag;

import com.heliu.ai.ai.api.AiAnswer;
import com.heliu.ai.ai.api.AiRequest;
import com.heliu.ai.ai.api.RetrievalService;
import com.heliu.ai.ai.demo.DemoRetrievalService;
import com.heliu.ai.document.domain.DocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "heliu.rag.enabled", havingValue = "true")
public class HaikuRagRetrievalService implements RetrievalService {
    private static final Logger log = LoggerFactory.getLogger(HaikuRagRetrievalService.class);

    private final HaikuRagClient ragClient;
    private final DemoRetrievalService fallback;

    public HaikuRagRetrievalService(HaikuRagClient ragClient, DocumentRepository documentRepository) {
        this.ragClient = ragClient;
        this.fallback = new DemoRetrievalService(documentRepository);
    }

    @Override
    public AiAnswer answer(AiRequest request) {
        try {
            HaikuRagClient.AnswerResponse answer = ragClient.answer(request);
            return new AiAnswer(answer.content(), answer.model(), answer.citations());
        } catch (Exception exception) {
            log.warn("haiku.rag 问答不可用，降级到 Java 演示检索：{}", exception.getMessage());
            return fallback.answer(request);
        }
    }
}
