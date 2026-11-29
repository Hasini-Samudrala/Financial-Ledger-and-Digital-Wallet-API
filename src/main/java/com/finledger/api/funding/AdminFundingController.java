package com.finledger.api.funding;

import com.finledger.api.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only funding endpoint ({@code POST /admin/funding}).
 */
@RestController
@RequestMapping("/admin/funding")
public class AdminFundingController {

    public record FundingRequest(String walletId, Long amountMinor, String currencyCode) {
    }

    private final FundingService fundingService;

    public AdminFundingController(FundingService fundingService) {
        this.fundingService = fundingService;
    }

    @PostMapping
    public ResponseEntity<FundingService.FundingResult> fundWallet(@RequestBody FundingRequest request) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR",
                    "Request body is required.");
        }
        FundingService.FundingResult result = fundingService.fundWallet(
                request.walletId(), request.amountMinor(), request.currencyCode());
        return ResponseEntity.ok(result);
    }
}
