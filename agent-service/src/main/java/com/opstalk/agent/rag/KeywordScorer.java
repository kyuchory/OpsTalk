package com.opstalk.agent.rag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 질문과 조각의 글자 일치 점수 (BM25). 의미 검색(임베딩)이 놓치는 낱말 일치를 보탭니다 (docs/ai-eval.md 3.1).
 *
 * <p>한글은 조사가 붙어 낱말이 그대로 겹치지 않으므로("반품은" vs "반품") 글자 2개씩 자른 조각으로, 영문·숫자는 낱말 그대로 비교합니다. 형태소 분석기 없이
 * 동작하고, 정책 문서처럼 조각이 수백 개 이하일 때를 위한 것입니다.
 */
final class KeywordScorer {

    private static final Pattern TOKEN = Pattern.compile("[\\p{IsHangul}]+|[a-z0-9_]+");
    private static final double K1 = 1.2;
    private static final double B = 0.75;

    /**
     * @param bm25 질문과 조각의 BM25 점수
     * @param coverage 질문의 글자 조각 중 이 조각에 있는 비율 (드문 조각일수록 무겁게, 0~1). 문서 어디에도 없는 조각은 가장 무겁게 쳐서, 정책과
     *     무관한 질문("환율 알려줘")은 0 에 가깝다
     */
    record Score(double bm25, double coverage) {}

    private KeywordScorer() {}

    static List<String> terms(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String token = m.group();
            if (Character.UnicodeScript.of(token.codePointAt(0))
                    == Character.UnicodeScript.HANGUL) {
                if (token.length() == 1) {
                    out.add(token);
                }
                for (int i = 0; i + 2 <= token.length(); i++) {
                    out.add(token.substring(i, i + 2));
                }
            } else if (token.length() >= 2) {
                out.add(token);
            }
        }
        return out;
    }

    static List<Score> score(String query, List<String> docs) {
        int n = docs.size();
        List<Map<String, Integer>> tfs = new ArrayList<>(n);
        Map<String, Integer> df = new HashMap<>();
        double totalLength = 0;
        for (String doc : docs) {
            Map<String, Integer> tf = new HashMap<>();
            for (String t : terms(doc)) {
                tf.merge(t, 1, Integer::sum);
            }
            tf.keySet().forEach(t -> df.merge(t, 1, Integer::sum));
            totalLength += tf.values().stream().mapToInt(Integer::intValue).sum();
            tfs.add(tf);
        }
        double avgLength = n == 0 ? 1 : Math.max(1, totalLength / n);
        Set<String> queryTerms = new LinkedHashSet<>(terms(query));

        Map<String, Double> idf = new HashMap<>();
        double idfTotal = 0;
        for (String t : queryTerms) {
            int d = df.getOrDefault(t, 0);
            double w = Math.log(1 + (n - d + 0.5) / (d + 0.5));
            idf.put(t, w);
            idfTotal += w;
        }

        List<Score> scores = new ArrayList<>(n);
        for (Map<String, Integer> tf : tfs) {
            int length = tf.values().stream().mapToInt(Integer::intValue).sum();
            double bm25 = 0;
            double matched = 0;
            for (String t : queryTerms) {
                int f = tf.getOrDefault(t, 0);
                if (f == 0) {
                    continue;
                }
                double w = idf.get(t);
                bm25 += w * f * (K1 + 1) / (f + K1 * (1 - B + B * length / avgLength));
                matched += w;
            }
            scores.add(new Score(bm25, idfTotal == 0 ? 0 : matched / idfTotal));
        }
        return scores;
    }
}
