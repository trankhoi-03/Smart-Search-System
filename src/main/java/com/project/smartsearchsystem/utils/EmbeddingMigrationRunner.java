package com.project.smartsearchsystem.utils;

import com.project.smartsearchsystem.entity.Book;
import com.project.smartsearchsystem.repository.BookRepository;
import com.project.smartsearchsystem.service.BookImportService;
import com.project.smartsearchsystem.service.EmbeddingService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;

@Component
public class EmbeddingMigrationRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(EmbeddingMigrationRunner.class);

    private final BookRepository bookRepository;
    private final EmbeddingService embeddingService;
    private final BookImportService bookImportService;

    // YOUR PERFECT CONFIGURATION
    private static final boolean FORCE_RE_MIGRATION = false;
    private static final boolean RUN_CSV_IMPORT = false;
    private static final int BATCH_SIZE = 500;

    public EmbeddingMigrationRunner(BookRepository bookRepository,
                                    EmbeddingService embeddingService,
                                    BookImportService bookImportService) {
        this.bookRepository = bookRepository;
        this.embeddingService = embeddingService;
        this.bookImportService = bookImportService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        log.info("Embedding migration runner started");

        if (RUN_CSV_IMPORT) {
            log.info("Starting CSV data import phase");
            bookImportService.importBooksFromCsv("BooksDataset.csv");
        } else {
            log.debug("Skipping CSV import phase");
        }

        boolean shouldRun = FORCE_RE_MIGRATION || args.containsOption("re-migrate");
        if (!shouldRun) return;

        log.info("Fetching embedding migration batch: batchSize={}", BATCH_SIZE);

        // Fetch only the first 100 books that need embeddings, sorted by ID
        Pageable pageRequest = PageRequest.of(0, BATCH_SIZE, Sort.by(Sort.Direction.ASC, "id"));
        List<Book> batchToMigrate = bookRepository.findByEmbeddingIsNull(pageRequest).getContent();

        if (batchToMigrate.isEmpty()) {
            log.info("Embedding migration complete; no books require embeddings");
            return;
        }

        log.info("Generating embeddings: batchCount={}", batchToMigrate.size());
        int processedThisBatch = 0;
        int totalFailed = 0;

        for (Book book : batchToMigrate) {
            String textToVectorized = buildTextToEmbed(book);

            if (textToVectorized.isEmpty()) continue;

            try {
                float[] vector = embeddingService.createEmbedding(textToVectorized);
                vector = normalizeVector(vector);

                book.setEmbedding(vector);
                processedThisBatch++;

                if (processedThisBatch % 10 == 0) {
                    log.debug("Embedding migration progress: processed={} total={}", processedThisBatch, batchToMigrate.size());
                }

                // API PROTECTION: Pause for half a second.
                Thread.sleep(500);

            } catch (Exception e) {
                totalFailed++;
                log.warn("Failed to generate embedding for bookId={}", book.getId(), e);
            }
        }

        // Save the single batch
        bookRepository.saveAll(batchToMigrate);
        log.info("Embedding migration batch saved: processed={}, failed={}", processedThisBatch, totalFailed);
    }

    private String buildTextToEmbed(Book book) {
        String title = book.getTitle() != null ? book.getTitle().trim() : "";
        String author = book.getAuthor() != null ? book.getAuthor().trim() : "";
        String desc = book.getDescription() != null ? book.getDescription().trim() : "";

        if (desc.contains("No description available") || desc.isEmpty()) {
            desc = "";
        }

        StringBuilder sb = new StringBuilder();
        if (!title.isEmpty()) {
            sb.append(title);
        }
        if (!author.isEmpty()) {
            sb.append(" by ").append(author);
        }
        if (!desc.isEmpty()) {
            sb.append(" ").append(desc);
        }

        return sb.toString().trim();
    }

    private float[] normalizeVector(float[] vec) {
        // Assuming your existing normalization logic is here or in EmbeddingService
        return vec;
    }
}
