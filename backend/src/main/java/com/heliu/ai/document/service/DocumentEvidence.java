package com.heliu.ai.document.service;

import com.heliu.ai.document.api.DocumentDtos.RiskItem;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;

final class DocumentEvidence {
    private DocumentEvidence() {}

    private static final Pattern SENTENCE = Pattern.compile("(?<=[。！？；])|\\R+|(?<=[.!?])\\s+");
    private static final Pattern NEGATED = Pattern.compile("(?:没有|不会|并无|不存在|未发现|无需担心|避免|防止|未出现|排除|无).{0,8}$|(?:未|不曾|并未)\\s*$");
    private static final Pattern RESOLVED = Pattern.compile("^.{0,5}(?:已消除|已解除|已解决|已排除|不存在|为零|(?:为|是)0(?:%(?!\\d)|(?=[。；\\s]|$)))");
    private record Signal(String label, Pattern words) {}
    private static final List<Signal> SIGNALS = List.of(
            new Signal("交付风险", Pattern.compile("延期|逾期|延误|无法按期|无法按时")),
            new Signal("预算风险", Pattern.compile("超出预算|预算不足|超预算|预算超支|资金短缺")),
            new Signal("资源或合规风险", Pattern.compile("资源冲突|人手不足|数据泄露|违约|违规")),
            new Signal("客户流失", Pattern.compile("客户流失|流失率")),
            new Signal("文中提示的风险", Pattern.compile("存在风险|面临.{0,10}风险|风险升高|风险描述|风险[：:]"))
    );

    static LinkedHashSet<String> passages(String text) {
        var passages = new LinkedHashSet<String>();
        if (text != null) SENTENCE.splitAsStream(text).map(String::strip)
                .filter(s -> !s.isEmpty()).forEach(passages::add);
        return passages;
    }

    static List<RiskItem> risks(String text) {
        List<RiskItem> result = new ArrayList<>();
        for (String sentence : passages(text)) {
            for (String part : sentence.split("[，,；;]")) {
                String clause = part.strip();
                if (clause.matches("^(?:风险|风险描述)[：:]\\s*(?:无|暂无|没有|未发现)?[。；]?$")) continue;
                for (Signal signal : SIGNALS) {
                    var match = signal.words().matcher(clause);
                    boolean found = false;
                    while (match.find()) {
                        if (NEGATED.matcher(clause.substring(0, match.start())).find()
                                || RESOLVED.matcher(clause.substring(match.end())).find()) continue;
                        result.add(new RiskItem("REVIEW", signal.label(), clause, null));
                        found = true;
                        break;
                    }
                    if (found) break;
                }
                if (result.size() == 12) return result;
            }
        }
        return result;
    }
}
