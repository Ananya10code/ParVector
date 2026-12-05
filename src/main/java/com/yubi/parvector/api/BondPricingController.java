package com.yubi.parvector.api;

import com.yubi.parvector.model.BondSpec;
import com.yubi.parvector.model.PricingResult;
import com.yubi.parvector.pricing.BondPricingEngine;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * ParVector REST API controller for live single and parallel-batch fixed-income pricing.
 */
@RestController
@RequestMapping("/api/v1/bonds")
public class BondPricingController {

    private final BondPricingEngine pricingEngine;

    public BondPricingController(BondPricingEngine pricingEngine) {
        this.pricingEngine = pricingEngine;
    }

    @PostMapping("/price")
    public ResponseEntity<PricingResult> priceSingle(@RequestBody BondSpec spec) {
        return ResponseEntity.ok(pricingEngine.evaluate(spec));
    }

    @PostMapping("/batch")
    public ResponseEntity<List<PricingResult>> priceBatch(@RequestBody List<BondSpec> specs) {
        List<PricingResult> results = specs.parallelStream()
                .map(pricingEngine::evaluate)
                .toList();
        return ResponseEntity.ok(results);
    }
}
