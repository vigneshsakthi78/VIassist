package com.example.rag.config;

import dev.langchain4j.data.segment.TextSegment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Compact in-memory keyword index. Stores truncated snippets only (no per-segment token sets)
 * so Render free-tier heap can hold Shore docs + slim learning pack.
 */
@Component
public class SegmentIndex {

    private static final Pattern TOKEN = Pattern.compile("[a-z0-9]{2,}");
    private static final Set<String> STOP = Set.of(
            "the", "and", "for", "with", "that", "this", "from", "have", "what", "when",
            "where", "how", "can", "you", "please", "about", "into", "your", "are", "is",
            "a", "an", "of", "to", "in", "on", "or", "be", "do", "me", "my", "we", "us",
            "it", "as", "by", "at", "if", "so", "not", "no", "yes", "all", "any");
    /** Keep only what retrieval may return to Gemini. */
    private static final int STORE_CHARS = 1600;

    private volatile IndexState state = IndexState.EMPTY;

    public synchronized void replaceAll(Collection<TextSegment> next) {
        if (next == null || next.isEmpty()) {
            state = IndexState.EMPTY;
            return;
        }

        List<TextSegment> stored = new ArrayList<>(Math.min(next.size(), 2048));
        Map<String, List<Integer>> inverted = new HashMap<>();
        int i = 0;
        for (TextSegment segment : next) {
            if (segment == null || segment.text() == null || segment.text().isBlank()) {
                continue;
            }
            String snippet = truncate(segment.text(), STORE_CHARS);
            Set<String> tokens = tokenize(snippet);
            if (tokens.isEmpty()) {
                continue;
            }
            stored.add(TextSegment.from(snippet));
            for (String token : tokens) {
                inverted.computeIfAbsent(token, k -> new ArrayList<>()).add(i);
            }
            i++;
            if (stored.size() >= 1500) {
                break;
            }
        }
        Map<String, int[]> frozen = new HashMap<>(Math.max(16, inverted.size()));
        for (Map.Entry<String, List<Integer>> e : inverted.entrySet()) {
            List<Integer> ids = e.getValue();
            int[] arr = new int[ids.size()];
            for (int j = 0; j < ids.size(); j++) {
                arr[j] = ids.get(j);
            }
            frozen.put(e.getKey(), arr);
        }
        state = new IndexState(List.copyOf(stored), Map.copyOf(frozen));
    }

    public synchronized void addAll(Collection<TextSegment> next) {
        if (next == null || next.isEmpty()) {
            return;
        }
        List<TextSegment> merged = new ArrayList<>(state.segments().size() + next.size());
        merged.addAll(state.segments());
        merged.addAll(next);
        replaceAll(merged);
    }

    public IndexState snapshotState() {
        return state;
    }

    public int size() {
        return state.segments().size();
    }

    static Set<String> tokenize(String text) {
        Set<String> out = new HashSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        var matcher = TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String token = matcher.group();
            if (!STOP.contains(token)) {
                out.add(token);
            }
        }
        return out;
    }

    private static String truncate(String text, int max) {
        String trimmed = text.trim();
        if (trimmed.length() <= max) {
            return trimmed;
        }
        return trimmed.substring(0, max);
    }

    public record IndexState(List<TextSegment> segments, Map<String, int[]> inverted) {
        static final IndexState EMPTY = new IndexState(List.of(), Map.of());
    }
}
