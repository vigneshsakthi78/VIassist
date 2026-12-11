package com.example.rag.config;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Speeds up chat by:
 * 1) Skipping Gemini query-embedding when the prompt already carries document lookup payload
 *    or is a trivial greeting.
 * 2) Caching recent retrieval results for identical questions.
 */
public final class FastContentRetriever implements ContentRetriever {

    private static final Logger log = LoggerFactory.getLogger(FastContentRetriever.class);
    private static final int CACHE_MAX = 64;

    private final ContentRetriever delegate;
    private final Map<String, List<Content>> cache = Collections.synchronizedMap(
            new LinkedHashMap<>(CACHE_MAX + 1, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<Content>> eldest) {
                    return size() > CACHE_MAX;
                }
            });

    public FastContentRetriever(ContentRetriever delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<Content> retrieve(Query query) {
        String text = query == null || query.text() == null ? "" : query.text();
        if (shouldSkipRetrieval(text)) {
            log.debug("Skip embedding retrieval for fast-path prompt ({} chars)", text.length());
            return List.of();
        }

        String key = normalize(text);
        List<Content> cached = cache.get(key);
        if (cached != null) {
            log.debug("Retrieval cache hit ({} chars)", text.length());
            return cached;
        }

        long t0 = System.nanoTime();
        List<Content> contents = delegate.retrieve(query);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        log.info("RAG retrieve {} hit(s) in {} ms", contents == null ? 0 : contents.size(), ms);
        List<Content> safe = contents == null ? List.of() : List.copyOf(contents);
        cache.put(key, safe);
        return safe;
    }

    static boolean shouldSkipRetrieval(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        if (text.contains("Document lookup instruction:")) {
            return true;
        }
        String compact = text.trim().toLowerCase(Locale.ROOT);
        return compact.length() <= 24
                && (compact.matches("hi+|hello+|hey+|thanks+|thank you!?|good (morning|afternoon|evening)!?")
                || compact.equals("ok")
                || compact.equals("okay"));
    }

    private static String normalize(String text) {
        return text.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
