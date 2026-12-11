package com.example.rag.config;

import com.example.rag.config.SegmentIndex.IndexState;
import com.example.rag.config.SegmentIndex.IndexedSegment;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Inverted-index keyword retrieval. Avoids scanning/tokenizing every segment per chat.
 */
public final class KeywordContentRetriever implements ContentRetriever {

    private static final Logger log = LoggerFactory.getLogger(KeywordContentRetriever.class);
    /** Cap prompt bloat so Gemini stays fast even when a hit is a long day-note chunk. */
    private static final int MAX_SNIPPET_CHARS = 1400;

    private final SegmentIndex segmentIndex;
    private final int maxResults;

    public KeywordContentRetriever(SegmentIndex segmentIndex, int maxResults) {
        this.segmentIndex = segmentIndex;
        this.maxResults = Math.max(1, maxResults);
    }

    @Override
    public List<Content> retrieve(Query query) {
        String text = query == null || query.text() == null ? "" : query.text();
        Set<String> tokens = SegmentIndex.tokenize(text);
        // "road map" (two words) must also match "roadmap" in OUR-ROADMAP.md
        if (text.toLowerCase(java.util.Locale.ROOT).contains("road")
                && text.toLowerCase(java.util.Locale.ROOT).contains("map")) {
            tokens = new java.util.HashSet<>(tokens);
            tokens.add("roadmap");
        }
        if (tokens.isEmpty()) {
            return List.of();
        }

        long t0 = System.nanoTime();
        IndexState state = segmentIndex.snapshotState();
        if (state.segments().isEmpty()) {
            return List.of();
        }

        Map<Integer, Integer> hitCounts = new HashMap<>();
        for (String token : tokens) {
            int[] postings = state.inverted().get(token);
            if (postings == null) {
                continue;
            }
            for (int id : postings) {
                hitCounts.merge(id, 1, Integer::sum);
            }
        }

        List<Scored> scored = new ArrayList<>(hitCounts.size());
        for (Map.Entry<Integer, Integer> e : hitCounts.entrySet()) {
            int hits = e.getValue();
            if (hits <= 0) {
                continue;
            }
            IndexedSegment indexed = state.segments().get(e.getKey());
            double score = (hits / (double) tokens.size()) * 10.0 + hits;
            score += Math.min(2.0, hits / (double) Math.max(8, indexed.tokens().size()) * 2.0);
            score += sourceBoost(indexed.segment().text());
            scored.add(new Scored(indexed.segment(), score));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());

        List<Content> out = new ArrayList<>(maxResults);
        for (int i = 0; i < scored.size() && out.size() < maxResults; i++) {
            out.add(Content.from(TextSegment.from(snippet(scored.get(i).segment().text()))));
        }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        log.info("Keyword retrieve {} hit(s) from {} candidates / {} segments in {} ms",
                out.size(), hitCounts.size(), state.segments().size(), ms);
        return out;
    }

    private static double sourceBoost(String segmentText) {
        if (segmentText == null) {
            return 0;
        }
        String head = segmentText.length() > 240 ? segmentText.substring(0, 240).toLowerCase() : segmentText.toLowerCase();
        if (head.contains("our-roadmap") || head.contains("49-vicky-learning-roadmap")) {
            return 8.0;
        }
        if (head.contains("roadmap-coverage") || head.contains("learning-notes/readme")) {
            return 5.0;
        }
        if (head.contains("/index.md") || head.contains("source: learning-notes")) {
            return 2.0;
        }
        if (head.contains("30-day") || head.contains("focus plan") || head.contains("productivity")) {
            return -3.0;
        }
        return 0;
    }

    private static String snippet(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.trim();
        if (trimmed.length() <= MAX_SNIPPET_CHARS) {
            return trimmed;
        }
        return trimmed.substring(0, MAX_SNIPPET_CHARS) + "\n…";
    }

    private record Scored(TextSegment segment, double score) {
    }
}
