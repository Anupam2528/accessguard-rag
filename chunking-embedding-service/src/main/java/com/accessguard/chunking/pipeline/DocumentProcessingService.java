package com.accessguard.chunking.pipeline;

import com.accessguard.chunking.events.DocumentEmbeddedPublisher;
import com.accessguard.chunking.index.ChunkIndexService;
import com.accessguard.chunking.status.DocumentStatusRepository;
import com.accessguard.events.DocumentUploadedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Orchestrates: CHUNKING -> download -> extract -> chunk -> embed -> index ->
 * EMBEDDED + document.embedded. Any failure marks the document FAILED with a
 * reason and never propagates - one bad document must not stall the partition.
 */
@Service
public class DocumentProcessingService {

    private static final Logger log = LoggerFactory.getLogger(DocumentProcessingService.class);

    private final DocumentStatusRepository statusRepository;
    private final S3DownloadService downloadService;
    private final TextExtractor textExtractor;
    private final TextChunker textChunker;
    private final EmbeddingService embeddingService;
    private final ChunkIndexService chunkIndexService;
    private final DocumentEmbeddedPublisher embeddedPublisher;

    public DocumentProcessingService(DocumentStatusRepository statusRepository,
                                     S3DownloadService downloadService,
                                     TextExtractor textExtractor,
                                     TextChunker textChunker,
                                     EmbeddingService embeddingService,
                                     ChunkIndexService chunkIndexService,
                                     DocumentEmbeddedPublisher embeddedPublisher) {
        this.statusRepository = statusRepository;
        this.downloadService = downloadService;
        this.textExtractor = textExtractor;
        this.textChunker = textChunker;
        this.embeddingService = embeddingService;
        this.chunkIndexService = chunkIndexService;
        this.embeddedPublisher = embeddedPublisher;
    }

    public void process(DocumentUploadedEvent event) {
        if (statusRepository.markChunking(event.documentId()) == 0) {
            // Replayed or stale event for a document this database doesn't
            // know (e.g. wiped dev data). Nothing to fail - just move on.
            log.warn("Ignoring event for unknown document {}", event.documentId());
            return;
        }
        try {
            byte[] raw = downloadService.download(event.s3Key());
            String text = textExtractor.extract(raw, event.contentType());
            List<String> chunks = textChunker.split(text);
            if (chunks.isEmpty()) {
                throw new TextExtractionException("Document contains no extractable text");
            }
            List<float[]> embeddings = embeddingService.embedAll(chunks);
            chunkIndexService.reindexDocument(event, chunks, embeddings);
            statusRepository.markEmbedded(event.documentId());
            embeddedPublisher.publish(event, chunks.size());
            log.info("Document {} embedded as {} chunks", event.documentId(), chunks.size());
        } catch (Exception e) {
            String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            log.error("Processing failed for document {}: {}", event.documentId(), reason, e);
            statusRepository.markFailed(event.documentId(), reason);
        }
    }
}
