package com.heliu.ai.document.service;

import com.heliu.ai.ai.api.AiAnswer;
import com.heliu.ai.ai.api.AiCitation;
import com.heliu.ai.document.domain.DocumentEntity;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

final class DocumentFactAnswer {
    private static final String NUMBER = "[0-9一二两三四五六七八九十百千万零]+";
    private static final Pattern REQUESTING_CUSTOMERS = Pattern.compile(
            "(" + NUMBER + ")\\s*家(?:重点)?(?:客户)?\\s*(?:[都曾已]|明确|主动|曾经|已经|也)*\\s*(?:提出|提及|要求|需要|反馈)");
    private static final Pattern MONEY = Pattern.compile("(?:人民币\\s*)?[\\d,]+(?:\\.\\d+)?\\s*(?:亿|万|千)?元");
    private static final Pattern REQUEST_SUBJECT = Pattern.compile(
            "(?:提出|提及|要求|需要|反馈)(?:了|过|对)?([^，。！？；？?\\n]{2,40})");
    private static final Pattern BUDGET_LABEL = Pattern.compile(
            "(?:^|的|[，,：:])([\\p{IsHan}A-Za-z0-9&&[^的]]{0,10}?预算)(?=金额|总额|为|是|有|多少|[？?]|$)");

    private DocumentFactAnswer() {}

    static Optional<AiAnswer> find(DocumentEntity document, String question) {
        String text = document.getExtractedText();
        if (text == null || text.isBlank()) return Optional.empty();
        List<String> sentences = Arrays.stream(text.split("(?<=[。！？!?])|[\\r\\n]+"))
                .map(String::strip).filter(s -> !s.isEmpty()).toList();
        var subject = REQUEST_SUBJECT.matcher(question);
        if ((question.contains("几家") || question.contains("多少家")) && subject.find()) {
            String topic = subject.group(1).strip().replaceFirst("(?:的?需求|的?要求)$", "");
            if (topic.isBlank()) return Optional.empty();
            for (String sentence : sentences) {
                if (!sentence.contains(topic)) continue;
                var match = REQUESTING_CUSTOMERS.matcher(sentence);
                if (match.find()) {
                    String count = match.group(1);
                    return Optional.of(cited(document, match.find() ? sentence : count + " 家", sentence));
                }
            }
            return Optional.of(missing("这份材料未给出明确提出" + topic + "需求的客户数量"));
        }
        String query = question.replaceFirst("^(?:请问|请告诉我|请说明)", "");
        var budgetLabel = BUDGET_LABEL.matcher(query);
        if (budgetLabel.find() && (query.contains("多少") || query.contains("金额") || query.contains("总额"))) {
            String label = budgetLabel.group(1);
            for (String sentence : sentences) {
                int pos = sentence.indexOf(label);
                if (pos < 0) continue;
                String clause = sentence.substring(pos + label.length()).split("[，；;。]", 2)[0];
                var amount = MONEY.matcher(clause);
                return Optional.of(cited(document, amount.find() ? amount.group() : sentence, sentence));
            }
            return Optional.of(missing("这份材料未提及" + label));
        }
        return Optional.empty();
    }

    private static AiAnswer cited(DocumentEntity doc, String answer, String quote) {
        return new AiAnswer(answer, "document-extract",
                List.of(new AiCitation(doc.getId(), doc.getName(), "原文证据", 1.0, quote)));
    }

    private static AiAnswer missing(String text) {
        return new AiAnswer(text, "document-extract", List.of());
    }
}
