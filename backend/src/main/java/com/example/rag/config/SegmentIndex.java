package com.example.rag.config;

import dev.langchain4j.data.segment.TextSegment;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory text segments for local (non-Gemini) retrieval.
 */
@Component
public class SegmentIndex {

    private final CopyOnWriteArrayList<TextSegment> segments = new CopyOnWriteArrayList<>();

    public void replaceAll(Collection<TextSegment> next) {
        segments.clear();
        if (next != null && !next.isEmpty()) {
            segments.addAll(next);
        }
    }

    public void addAll(Collection<TextSegment> next) {
        if (next == null || next.isEmpty()) {
            return;
        }
        segments.addAll(next);
    }

    public void add(TextSegment segment) {
        if (segment != null) {
            segments.add(segment);
        }
    }

    public List<TextSegment> snapshot() {
        return new ArrayList<>(segments);
    }

    public int size() {
        return segments.size();
    }
}
