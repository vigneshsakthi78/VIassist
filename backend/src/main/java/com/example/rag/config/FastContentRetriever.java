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
 * Chat-path retrieval wrapper:
 * 1) Skip retrieval for document-lookup payloads and trivial greetings
 * 2) Cache recent retrieval results
 */
public final class FastContentRetriever implements ContentRetriever {

    private static final Logger log = LoggerFactory.getLogger(FastContentRetriever.class);
    private static final int CACHE_MAX = 128;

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
            log.debug("Skip retrieval for fast-path prompt ({} chars)", text.length());
            return List.of();
        }

        String key = normalize(text);
        List<Content> cached = cache.get(key);
        if (cached != null) {
            log.debug("Retrieval cache hit ({} chars)", text.length());
            return cached;
        }

        List<Content> contents = delegate.retrieve(query);
        List<Content> safe = contents == null ? List.of() : List.copyOf(contents);
        cache.put(key, safe);
        return safe;
    }

    static boolean shouldSkipRetrieval(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        if (text.contains("Document lookup instruction:")
                || text.contains("Roadmap instruction:")
                || text.contains("Lesson note instruction:")) {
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
