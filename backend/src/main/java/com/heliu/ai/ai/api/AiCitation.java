package com.heliu.ai.ai.api;

public record AiCitation(String sourceId, String sourceName, String location, double score, String quote) {
    public AiCitation(String sourceId, String sourceName, String location, double score) {
        this(sourceId, sourceName, location, score, null);
    }
}
