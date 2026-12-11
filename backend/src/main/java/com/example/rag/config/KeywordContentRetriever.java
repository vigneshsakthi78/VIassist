package com.example.rag.config;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Local keyword / token-overlap retrieval. Avoids a Gemini embedding API call on every chat.
 */
public final class KeywordContentRetriever implements ContentRetriever {

    private static final Logger log = LoggerFactory.getLogger(KeywordContentRetriever.class);
    private static final Pattern TOKEN = Pattern.compile("[a-z0-9]{2,}");
    private static final Set<String> STOP = Set.of(
            "the", "and", "for", "with", "that", "this", "from", "have", "what", "when",
            "where", "how", "can", "you", "please", "about", "into", "your", "are", "is",
            "a", "an", "of", "to", "in", "on", "or", "be", "do", "me", "my", "we", "us");

    private final SegmentIndex segmentIndex;
    private final int maxResults;

    public KeywordContentRetriever(SegmentIndex segmentIndex, int maxResults) {
        this.segmentIndex = segmentIndex;
        this.maxResults = Math.max(1, maxResults);
    }

    @Override
    public List<Content> retrieve(Query query) {
        String text = query == null || query.text() == null ? "" : query.text();
        Set<String> tokens = tokens(text);
        if (tokens.isEmpty()) {
            return List.of();
        }

        long t0 = System.nanoTime();
        List<Scored> scored = new ArrayList<>();
        for (TextSegment segment : segmentIndex.snapshot()) {
            if (segment == null || segment.text() == null || segment.text().isBlank()) {
                continue;
            }
            double score = score(tokens, segment.text());
            if (score > 0) {
                scored.add(new Scored(segment, score));
            }
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());

        List<Content> out = new ArrayList<>(maxResults);
        for (int i = 0; i < scored.size() && out.size() < maxResults; i++) {
            out.add(Content.from(scored.get(i).segment()));
        }
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        log.info("Keyword retrieve {} hit(s) from {} segments in {} ms", out.size(), segmentIndex.size(), ms);
        return out;
    }

    private static double score(Set<String> queryTokens, String segmentText) {
        Set<String> segmentTokens = tokens(segmentText);
        if (segmentTokens.isEmpty()) {
            return 0;
        }
        int hits = 0;
        for (String token : queryTokens) {
            if (segmentTokens.contains(token)) {
                hits++;
            }
        }
        if (hits == 0) {
            return 0;
        }
        // Prefer denser overlap; slight boost for more absolute hits
        return (hits / (double) queryTokens.size()) * 10.0 + hits;
    }

    private static Set<String> tokens(String text) {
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

    private record Scored(TextSegment segment, double score) {
    }
}
