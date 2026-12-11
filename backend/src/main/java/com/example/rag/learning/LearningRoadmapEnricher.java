package com.example.rag.learning;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Deterministic context for roadmap / syllabus questions so chat does not
 * answer with a productivity Focus Plan or a random schedule snippet.
 */
@Component
public class LearningRoadmapEnricher {

    private static final Logger log = LoggerFactory.getLogger(LearningRoadmapEnricher.class);
    private static final Pattern ROADMAP_INTENT = Pattern.compile(
            "(?i)\\b(road\\s*map|roadmap|syllabus|curriculum|study\\s+order|learning\\s+path|"
                    + "our\\s+plan|tracks?\\s+list|list\\s+(out\\s+)?(our\\s+)?(tracks?|plan|roadmap)|"
                    + "6[- ]?month|six[- ]?month)\\b");

    private volatile String cachedExcerpt;

    public boolean matches(String userMessage) {
        if (userMessage == null || userMessage.isBlank()) {
            return false;
        }
        return ROADMAP_INTENT.matcher(userMessage).find();
    }

    public String enrich(String userMessage) {
        if (!matches(userMessage)) {
            return userMessage;
        }
        String excerpt = loadExcerpt();
        log.info("Injected learning roadmap excerpt ({} chars) for roadmap-intent question", excerpt.length());
        return """
                Roadmap instruction: The user asked for OUR learning roadmap / tracks.
                Answer with ## Learning Roadmap.
                Include: (1) the 6-month month table, (2) the nine tracks in study order with INDEX paths,
                (3) where to open next (OUR-ROADMAP.md week-by-week).
                Do NOT use ## Focus Plan. Do NOT invent hour-by-hour calendar blocks or meetings.
                Use only the roadmap excerpt below (and any retrieved learning-notes).

                --- Roadmap excerpt ---
                %s
                --- End excerpt ---

                User question: %s
                """.formatted(excerpt, userMessage);
    }

    private String loadExcerpt() {
        String local = cachedExcerpt;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            if (cachedExcerpt != null) {
                return cachedExcerpt;
            }
            StringBuilder sb = new StringBuilder(12_000);
            appendResource(sb, "docs/49-vicky-learning-roadmap.txt", 8_000);
            appendResource(sb, "learning-notes/OUR-ROADMAP.md", 6_000);
            appendResource(sb, "learning-notes/README.md", 4_000);
            cachedExcerpt = sb.toString();
            return cachedExcerpt;
        }
    }

    private static void appendResource(StringBuilder sb, String classpath, int maxChars) {
        try {
            ClassPathResource resource = new ClassPathResource(classpath);
            if (!resource.exists()) {
                return;
            }
            try (InputStream in = resource.getInputStream()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
                if (text.length() > maxChars) {
                    text = text.substring(0, maxChars) + "\n…";
                }
                sb.append("Source: ").append(classpath).append("\n\n").append(text).append("\n\n");
            }
        } catch (Exception e) {
            log.warn("Could not load {}: {}", classpath, e.getMessage());
        }
    }
}
