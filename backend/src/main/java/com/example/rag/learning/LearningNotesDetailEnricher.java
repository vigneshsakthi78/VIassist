package com.example.rag.learning;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * On-demand lesson notes: catalog stays tiny in memory; full day-note bodies
 * are read from the classpath only when a study question matches.
 * Avoids the Render OOM that came from indexing every note into SegmentIndex.
 */
@Component
public class LearningNotesDetailEnricher {

    private static final Logger log = LoggerFactory.getLogger(LearningNotesDetailEnricher.class);
    private static final Pattern TOKEN = Pattern.compile("[a-z0-9]{2,}");
    private static final Pattern HEADING = Pattern.compile("(?m)^#+\\s+(.+)$");
    private static final Pattern STUDY_INTENT = Pattern.compile(
            "(?i)\\b(explain|describe|detail|teach|learn|revise|revision|module|day[- ]?\\d|"
                    + "jvm|heap|gc|garbage|class\\s*load|spring|hibernate|sql|kafka|angular|"
                    + "concurrency|thread|dsa|algorithm|system\\s*design|lld|docker|aws|"
                    + "interview|flashcard|weak\\s*spot|what\\s+is|how\\s+does|walk\\s*me)\\b");
    private static final Set<String> STOP = Set.of(
            "the", "and", "for", "with", "that", "this", "from", "have", "what", "when",
            "where", "how", "can", "you", "please", "about", "into", "your", "are", "is",
            "a", "an", "of", "to", "in", "on", "or", "be", "do", "me", "my", "we", "us",
            "explain", "describe", "detail", "teach", "learn", "based", "curriculum");

    private static final int MAX_NOTES = 2;
    private static final int MAX_CHARS_PER_NOTE = 14_000;
    private static final int CATALOG_SNIPPET = 900;

    private volatile List<CatalogEntry> catalog = List.of();

    @PostConstruct
    void buildCatalog() {
        try {
            PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
            Resource[] resources = resolver.getResources("classpath*:learning-notes/**/*.md");
            List<CatalogEntry> entries = new ArrayList<>();
            for (Resource resource : resources) {
                if (!resource.isReadable() || resource.getFilename() == null) {
                    continue;
                }
                String uri;
                try {
                    uri = resource.getURI().toString();
                } catch (Exception e) {
                    continue;
                }
                int idx = uri.indexOf("learning-notes/");
                if (idx < 0) {
                    continue;
                }
                String relative = uri.substring(idx).replace('\\', '/');
                String name = resource.getFilename().toLowerCase(Locale.ROOT);
                if (!isLessonCandidate(name, relative)) {
                    continue;
                }
                try (InputStream in = resource.getInputStream()) {
                    String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    if (text.isBlank()) {
                        continue;
                    }
                    String title = firstHeading(text);
                    String head = text.length() > CATALOG_SNIPPET ? text.substring(0, CATALOG_SNIPPET) : text;
                    Set<String> tokens = tokenize(relative + " " + title + " " + head);
                    entries.add(new CatalogEntry(relative, title, tokens));
                }
            }
            catalog = List.copyOf(entries);
            log.info("Learning-notes detail catalog ready: {} lesson files (on-demand load)", catalog.size());
        } catch (Exception e) {
            log.error("Failed to build learning-notes catalog: {}", e.getMessage(), e);
            catalog = List.of();
        }
    }

    public int size() {
        return catalog.size();
    }

    public String enrich(String userMessage) {
        if (userMessage == null || userMessage.isBlank()) {
            return userMessage;
        }
        // Roadmap / doc-lookup payloads are handled elsewhere
        if (userMessage.contains("Roadmap instruction:")
                || userMessage.contains("Document lookup instruction:")
                || userMessage.contains("Lesson note instruction:")) {
            return userMessage;
        }
        if (catalog.isEmpty()) {
            return userMessage;
        }
        if (!STUDY_INTENT.matcher(userMessage).find() && !looksLikeTopicAsk(userMessage)) {
            return userMessage;
        }

        Set<String> queryTokens = tokenize(userMessage);
        if (userMessage.toLowerCase(Locale.ROOT).contains("road")
                && userMessage.toLowerCase(Locale.ROOT).contains("map")) {
            queryTokens = new HashSet<>(queryTokens);
            queryTokens.add("roadmap");
        }
        if (queryTokens.isEmpty()) {
            return userMessage;
        }

        List<Scored> scored = new ArrayList<>();
        for (CatalogEntry entry : catalog) {
            int hits = 0;
            for (String token : queryTokens) {
                if (entry.tokens().contains(token)) {
                    hits++;
                }
            }
            if (hits == 0) {
                continue;
            }
            double score = hits + pathBoost(entry.relative(), queryTokens);
            scored.add(new Scored(entry, score));
        }
        if (scored.isEmpty()) {
            return userMessage;
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());

        StringBuilder notes = new StringBuilder();
        int used = 0;
        for (Scored s : scored) {
            if (used >= MAX_NOTES) {
                break;
            }
            String body = readNote(s.entry().relative(), MAX_CHARS_PER_NOTE);
            if (body.isBlank()) {
                continue;
            }
            notes.append("### ").append(s.entry().relative()).append(" — ").append(s.entry().title()).append("\n\n");
            notes.append(body).append("\n\n");
            used++;
        }
        if (used == 0) {
            return userMessage;
        }

        log.info("Injected {} learning-note(s) for detailed study answer", used);
        return """
                Lesson note instruction: Answer from the lesson notes below with clear detail.
                Use ## Lesson Explain with: short overview, then numbered sections matching the note,
                key examples / tables, common mistakes, and 2–3 interview questions from the note when present.
                Prefer the note's wording and examples; do not invent APIs or facts not in the notes.
                Cite the Source path. Do NOT use ## Focus Plan.

                --- Lesson notes ---
                %s
                --- End lesson notes ---

                User question: %s
                """.formatted(notes, userMessage);
    }

    private static boolean looksLikeTopicAsk(String message) {
        String m = message.trim();
        return m.length() >= 8 && m.length() <= 160
                && !m.contains("http")
                && TOKEN.matcher(m.toLowerCase(Locale.ROOT)).results().count() >= 2;
    }

    private static boolean isLessonCandidate(String name, String relative) {
        String lower = relative.toLowerCase(Locale.ROOT);
        if (lower.contains("/scratch/") || lower.contains("practice") || lower.contains("problem-bank")) {
            return false;
        }
        if (name.startsWith("day-")) {
            return true;
        }
        // Allow compact revision sheets for “revise X” asks
        return lower.contains("/revision/")
                && (name.contains("master") || name.contains("weak-spots") || name.contains("scenarios"));
    }

    private static double pathBoost(String relative, Set<String> queryTokens) {
        String lower = relative.toLowerCase(Locale.ROOT);
        double boost = 0;
        if (queryTokens.contains("jvm") || queryTokens.contains("heap") || queryTokens.contains("gc")
                || queryTokens.contains("garbage") || queryTokens.contains("classloader")) {
            if (lower.contains("jvm") || lower.contains("memory") || lower.contains("garbage")) {
                boost += 4;
            }
        }
        if (queryTokens.contains("spring") && lower.contains("spring")) {
            boost += 3;
        }
        if (queryTokens.contains("sql") && (lower.contains("sql") || lower.contains("backend"))) {
            boost += 2;
        }
        if (queryTokens.contains("angular") && lower.contains("frontend")) {
            boost += 3;
        }
        if ((queryTokens.contains("module") || queryTokens.contains("1"))
                && (lower.contains("jvm") || lower.contains("day-49") || lower.contains("day-33"))) {
            boost += 2;
        }
        return boost;
    }

    private static String readNote(String relative, int maxChars) {
        try {
            ClassPathResource direct = new ClassPathResource(relative);
            if (direct.exists()) {
                try (InputStream in = direct.getInputStream()) {
                    return clip(new String(in.readAllBytes(), StandardCharsets.UTF_8).trim(), maxChars);
                }
            }
            Resource[] resources = new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:" + relative);
            for (Resource resource : resources) {
                if (!resource.isReadable()) {
                    continue;
                }
                try (InputStream in = resource.getInputStream()) {
                    return clip(new String(in.readAllBytes(), StandardCharsets.UTF_8).trim(), maxChars);
                }
            }
        } catch (Exception e) {
            log.warn("Could not read {}: {}", relative, e.getMessage());
        }
        return "";
    }

    private static String clip(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "\n…";
    }

    private static String firstHeading(String text) {
        Matcher matcher = HEADING.matcher(text);
        if (matcher.find()) {
            return matcher.group(1).trim();
        }
        return "(untitled)";
    }

    private static Set<String> tokenize(String text) {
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

    private record CatalogEntry(String relative, String title, Set<String> tokens) {
    }

    private record Scored(CatalogEntry entry, double score) {
    }
}
