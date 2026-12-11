package com.example.rag.config;

import com.example.rag.learning.ChatLearningService;
import com.example.rag.learning.DataPaths;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.loader.FileSystemDocumentLoader;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

@Configuration
@EnableConfigurationProperties(RagProperties.class)
public class RagConfig {

    private static final Logger log = LoggerFactory.getLogger(RagConfig.class);

    private static final int CHUNK_SIZE = 2800;
    private static final int CHUNK_OVERLAP = 80;
    /** Cap each learning-note body so huge roadmaps do not explode heap. */
    private static final int MAX_LEARNING_NOTE_CHARS = 20_000;
    private static final int MAX_DOC_CHARS = 40_000;

    @Bean
    ApplicationRunner segmentIndexRunner(SegmentIndex segmentIndex, RagProperties properties) {
        AtomicBoolean started = new AtomicBoolean(false);
        return args -> {
            if (!started.compareAndSet(false, true)) {
                return;
            }
            try {
                int count = buildSegmentIndex(segmentIndex, properties);
                log.info("Local keyword segment index ready ({} segments). Chat path skips Gemini embeddings.",
                        count);
            } catch (OutOfMemoryError oom) {
                log.error("Segment index OOM — serving with empty KB. Slim learning-notes pack required.", oom);
                System.gc();
            } catch (Exception e) {
                log.error("Segment index build failed: {}", e.getMessage(), e);
            }
        };
    }

    @Bean
    ContentRetriever contentRetriever(SegmentIndex segmentIndex) {
        // Do not build the index here — that blocked Tomcat and OOMed Render free tier.
        // ApplicationRunner fills SegmentIndex after the port is bound.
        return new FastContentRetriever(new KeywordContentRetriever(segmentIndex, 2));
    }

    @Bean
    ChatMemory chatMemory() {
        return MessageWindowChatMemory.withMaxMessages(2);
    }

    @Bean
    WebMvcConfigurer corsConfigurer(RagProperties properties) {
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                String[] origins = java.util.Arrays.stream(properties.getCorsOrigins().split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .toArray(String[]::new);
                registry.addMapping("/api/**")
                        .allowedOriginPatterns(origins)
                        .allowedMethods("GET", "POST", "OPTIONS")
                        .allowedHeaders("*")
                        .allowCredentials(false);
            }
        };
    }

    private int buildSegmentIndex(SegmentIndex segmentIndex, RagProperties properties) throws IOException {
        List<Document> documents = loadDocuments(properties);
        var splitter = DocumentSplitters.recursive(CHUNK_SIZE, CHUNK_OVERLAP);
        List<TextSegment> segments = new ArrayList<>();
        for (Document document : documents) {
            segments.addAll(splitter.split(document));
        }
        log.info("Split into {} raw segments before compact index", segments.size());
        segmentIndex.replaceAll(segments);
        return segmentIndex.size();
    }

    private List<Document> loadDocuments(RagProperties properties) throws IOException {
        List<Document> documents = new ArrayList<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

        documents.addAll(loadClasspathDocs(resolver, "classpath:docs/*", "docs", MAX_DOC_CHARS, false));
        documents.addAll(loadClasspathDocs(
                resolver, "classpath*:learning-notes/**/*.md", "learning-notes",
                MAX_LEARNING_NOTE_CHARS, true));

        String docsPath = properties.getDocsPath();
        if (docsPath != null && !docsPath.isBlank()) {
            Path path = Paths.get(docsPath);
            if (!Files.isDirectory(path)) {
                throw new IllegalArgumentException("rag.docs-path is not a directory: " + path.toAbsolutePath());
            }
            log.info("Loading extra documents from filesystem: {}", path.toAbsolutePath());
            documents.addAll(FileSystemDocumentLoader.loadDocumentsRecursively(path));
        }

        Path learned = ChatLearningService.learnedFile();
        if (Files.isRegularFile(learned)) {
            String all = Files.readString(learned, StandardCharsets.UTF_8);
            String[] blocks = all.split("\\n\\n(?=Learned chat Q&A)");
            int added = 0;
            for (String block : blocks) {
                String trimmed = block.trim();
                if (!trimmed.isEmpty()) {
                    documents.add(Document.from(trimmed));
                    added++;
                }
            }
            if (added > 0) {
                log.info("Included {} learned chat document(s) from {}", added, learned);
            }
        }
        log.info("Loaded {} KB document(s). Durable data dir: {} (learned={})",
                documents.size(), DataPaths.dataDir(), DataPaths.learnedChatFile());
        return documents;
    }

    private List<Document> loadClasspathDocs(
            PathMatchingResourcePatternResolver resolver,
            String pattern,
            String label,
            int maxChars,
            boolean learningNotesFilter) throws IOException {
        List<Document> documents = new ArrayList<>();
        int skipped = 0;
        Resource[] resources = resolver.getResources(pattern);
        for (Resource resource : resources) {
            if (!resource.isReadable() || resource.getFilename() == null) {
                continue;
            }
            String source;
            try {
                source = resource.getURI().toString();
            } catch (Exception e) {
                source = resource.getFilename();
            }
            int idx = source.indexOf(label + "/");
            String relative = idx >= 0 ? source.substring(idx) : resource.getFilename();
            if (learningNotesFilter && !includeLearningNote(relative)) {
                skipped++;
                continue;
            }
            try (InputStream in = resource.getInputStream()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                if (text.isBlank()) {
                    continue;
                }
                if (text.length() > maxChars) {
                    text = text.substring(0, maxChars) + "\n…";
                }
                documents.add(Document.from("Source: " + relative + "\n\n" + text));
            }
        }
        log.info("Loaded {} document(s) from {} (skipped {})", documents.size(), label, skipped);
        return documents;
    }

    /**
     * Render-safe filter: indexes, roadmaps, revision summaries — not full day notes.
     */
    static boolean includeLearningNote(String relativePath) {
        if (relativePath == null) {
            return false;
        }
        String lower = relativePath.toLowerCase(Locale.ROOT).replace('\\', '/');
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        if (name.startsWith("day-") || name.contains("practice") || name.contains("problem-bank")) {
            return false;
        }
        if (name.equals("index.md") || name.equals("readme.md")
                || name.equals("our-roadmap.md") || name.equals("roadmap-coverage.md")) {
            return true;
        }
        if (lower.contains("/revision/")) {
            return name.contains("master")
                    || name.contains("revision-plan")
                    || name.contains("flashcards")
                    || name.contains("weak-spots")
                    || name.contains("scenarios")
                    || name.contains("cheatsheet")
                    || name.contains("cheat-sheet");
        }
        return false;
    }
}
