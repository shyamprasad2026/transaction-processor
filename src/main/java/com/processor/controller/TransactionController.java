package com.processor.controller;

import com.processor.domain.ProcessingSummary;
import com.processor.domain.TransactionRequest;
import com.processor.service.TransactionProcessingEngine;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/transactions")
public class TransactionController {

    private final TransactionProcessingEngine coreEngine;

    public TransactionController(TransactionProcessingEngine coreEngine) {
        this.coreEngine = coreEngine;
    }

    @PostMapping("/batch-ingest")
    public ResponseEntity<ProcessingSummary> ingestCommonModelBatch(@RequestBody List<TransactionRequest> batchStream) {
        if (batchStream == null || batchStream.isEmpty()) {
            return ResponseEntity.badRequest().build();
        }
        ProcessingSummary summaryMetrics = coreEngine.processBatch(batchStream);
        return ResponseEntity.ok(summaryMetrics);
    }
}
