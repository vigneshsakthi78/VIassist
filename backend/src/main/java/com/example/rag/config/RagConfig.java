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
import java.util.concurrent.atomic.AtomicBoolean;

@Configuration
@EnableConfigurationProperties(RagProperties.class)
public class RagConfig {

    private static final Logger log = LoggerFactory.getLogger(RagConfig.class);

    private static final int CHUNK_SIZE = 3500;
    private static final int CHUNK_OVERLAP = 120;

    @Bean
    ApplicationRunner segmentIndexRunner(SegmentIndex segmentIndex, RagProperties properties) {
        AtomicBoolean started = new AtomicBoolean(false);
        return args -> {
            if (!started.compareAndSet(false, true)) {
                return;
            }
            if (segmentIndex.size() > 0) {
                log.info("Local keyword segment index already ready ({} segments).", segmentIndex.size());
                return;
            }
            try {
                int count = buildSegmentIndex(segmentIndex, properties);
                log.info("Local keyword segment index ready ({} segments). Chat path skips Gemini embeddings.",
                        count);
            } catch (Exception e) {
                log.error("Segment index build failed: {}", e.getMessage(), e);
            }
        };
    }

    @Bean
    ContentRetriever contentRetriever(SegmentIndex segmentIndex, RagProperties properties) throws IOException {
        if (segmentIndex.size() == 0) {
            buildSegmentIndex(segmentIndex, properties);
        }
        // 2 short snippets keep Gemini prompts small (main chat latency lever after retrieval).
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
        segmentIndex.replaceAll(segments);
        return segmentIndex.size();
    }

    private List<Document> loadDocuments(RagProperties properties) throws IOException {
        List<Document> documents = new ArrayList<>();
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();

        // Always load packaged Shore/DMS docs + Vicky learning-notes pack.
        documents.addAll(loadClasspathDocs(resolver, "classpath:docs/*", "docs"));
        documents.addAll(loadClasspathDocs(resolver, "classpath*:learning-notes/**/*.md", "learning-notes"));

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
            String label) throws IOException {
        List<Document> documents = new ArrayList<>();
        Resource[] resources = resolver.getResources(pattern);
        for (Resource resource : resources) {
            if (!resource.isReadable() || resource.getFilename() == null) {
                continue;
            }
            try (InputStream in = resource.getInputStream()) {
                String text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                if (text.isBlank()) {
                    continue;
                }
                String source = resource.getURI().toString();
                int idx = source.indexOf(label + "/");
                String relative = idx >= 0 ? source.substring(idx) : resource.getFilename();
                documents.add(Document.from("Source: " + relative + "\n\n" + text));
            }
        }
        log.info("Loaded {} document(s) from classpath pattern {} ({})", documents.size(), pattern, label);
        return documents;
    }
}
