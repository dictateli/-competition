package com.heliu.ai.document.service;

import com.heliu.ai.document.domain.DocumentEntity;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class DocumentFactAnswerTest {
    private static DocumentEntity document(String text) {
        return new DocumentEntity("doc-test", "workspace", "访谈反馈", "text/plain", text.length(), text);
    }

    @Test
    void answersWithTheMatchingCountAndItsExactSourceSentence() {
        String source = "数据导出需求近 30 天提及率增长 180%，7 家重点客户中有 5 家明确提出。";
        String question = "7 家重点客户中有几家明确提出数据导出需求？请给出原句。";
        var answer = DocumentFactAnswer.find(document("访问了 12 家客户。" + source), question).orElseThrow();
        assertThat(answer.content()).isEqualTo("5 家");
        assertThat(answer.citations()).singleElement().satisfies(cite -> {
            assertThat(cite.sourceId()).isEqualTo("doc-test");
            assertThat(cite.quote()).isEqualTo(source);
        });
        assertThat(DocumentFactAnswer.find(document("批量审批是首要诉求，有 2 家客户明确提出。"),
                "有多少家客户明确提出批量审批需求？").orElseThrow().content()).isEqualTo("2 家");
        assertThat(DocumentFactAnswer.find(document(source.replace("5 家", "3 家")), question)
                .orElseThrow().content()).isEqualTo("3 家");
    }

    @Test
    void distinguishesAnAbsentBudgetFromAnAmountActuallyInTheSource() {
        String question = "这份材料批准的采购预算是多少元？";
        var missing = DocumentFactAnswer.find(document("营销预算为 500 元。"), question).orElseThrow();
        assertThat(missing.content()).isEqualTo("这份材料未提及采购预算");
        assertThat(missing.citations()).isEmpty();
        var present = DocumentFactAnswer.find(document("采购预算为 12 万元。"), question).orElseThrow();
        assertThat(present.content()).isEqualTo("12 万元");
        assertThat(present.citations().get(0).quote()).isEqualTo("采购预算为 12 万元。");
    }
}
