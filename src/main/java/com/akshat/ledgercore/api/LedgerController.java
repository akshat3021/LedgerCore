package com.akshat.ledgercore.api;

import java.util.UUID;
import com.akshat.ledgercore.account.AccountService;
import com.akshat.ledgercore.account.AccountSnapshot;
import com.akshat.ledgercore.ledger.IdempotentLedgerService;
import com.akshat.ledgercore.ledger.IdempotentResult;
import com.akshat.ledgercore.reconciliation.ReconciliationReport;
import com.akshat.ledgercore.reconciliation.ReconciliationService;
import com.akshat.ledgercore.security.ApiPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
class LedgerController {
    private final AccountService accounts;
    private final IdempotentLedgerService keyed;
    private final LedgerQueries queries;
    private final ReconciliationService reconciliation;

    LedgerController(AccountService accounts, IdempotentLedgerService keyed, LedgerQueries queries,
                     ReconciliationService reconciliation) {
        this.accounts = accounts;
        this.keyed = keyed;
        this.queries = queries;
        this.reconciliation = reconciliation;
    }

    @PostMapping("/accounts")
    ResponseEntity<ApiModels.Account> create(@AuthenticationPrincipal ApiPrincipal principal,
                                             @RequestBody(required = false) ApiModels.CreateAccount request) {
        return ResponseEntity.status(201).body(ApiModels.Account.from(accounts.createUserAccount(principal.id())));
    }

    @GetMapping("/accounts")
    ApiModels.Page<ApiModels.Account> list(@AuthenticationPrincipal ApiPrincipal principal,
                                         @RequestParam(required = false) UUID after,
                                         @RequestParam(defaultValue = "50") int limit) {
        return queries.accounts(principal.id(), after, limit(limit));
    }

    @GetMapping("/accounts/{id}")
    ApiModels.Account account(@AuthenticationPrincipal ApiPrincipal principal, @PathVariable UUID id) {
        return ApiModels.Account.from(owned(principal, id));
    }

    @GetMapping("/accounts/{id}/transactions")
    ApiModels.Page<ApiModels.Transaction> history(@AuthenticationPrincipal ApiPrincipal principal, @PathVariable UUID id,
                                                  @RequestParam(required = false) UUID after,
                                                  @RequestParam(defaultValue = "50") int limit) {
        owned(principal, id);
        return queries.history(principal.id(), id, after, limit(limit));
    }

    @GetMapping("/transactions/{id}")
    ApiModels.Transaction transaction(@AuthenticationPrincipal ApiPrincipal principal, @PathVariable UUID id) {
        return queries.transaction(principal.id(), id);
    }

    @GetMapping("/transactions/{id}/journal")
    ApiModels.Journal journal(@AuthenticationPrincipal ApiPrincipal principal, @PathVariable UUID id) {
        return queries.journal(principal.id(), id);
    }

    @PostMapping("/transfers")
    ResponseEntity<?> transfer(@AuthenticationPrincipal ApiPrincipal principal,
                               @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody ApiModels.Transfer request) {
        owned(principal, request.sourceAccountId());
        requireUserDestination(request.destinationAccountId());
        return outcome(keyed.transfer(key, request.sourceAccountId(), request.destinationAccountId(),
                principal.id(), request.currency(), ApiModels.amount(request.amountMinor())));
    }

    @PostMapping("/admin/funding")
    ResponseEntity<?> fund(@AuthenticationPrincipal ApiPrincipal principal,
                           @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody ApiModels.Funding request) {
        requireUserDestination(request.destinationAccountId());
        return outcome(keyed.fund(key, request.destinationAccountId(), principal.id(), request.currency(),
                ApiModels.amount(request.amountMinor())));
    }

    @PostMapping("/admin/reversals")
    ResponseEntity<?> reverse(@AuthenticationPrincipal ApiPrincipal principal,
                              @RequestHeader("Idempotency-Key") String key, @Valid @RequestBody ApiModels.Reversal request) {
        return outcome(keyed.reverse(key, request.originalTransactionId(), principal.id()));
    }

    @GetMapping("/admin/reconciliation")
    ReconciliationReport reconcile() { return reconciliation.reconcile(); }

    private AccountSnapshot owned(ApiPrincipal principal, UUID id) {
        var account = accounts.getAccount(id);
        if (account.type() != AccountSnapshot.Type.USER_LIABILITY || !principal.id().equals(account.ownerId())) {
            throw new ApiErrors.NotFound();
        }
        return account;
    }

    private void requireUserDestination(UUID id) {
        if (accounts.getAccount(id).type() != AccountSnapshot.Type.USER_LIABILITY) {
            throw new ApiErrors.NotFound();
        }
    }

    private static int limit(int limit) {
        if (limit < 1 || limit > 100) throw new IllegalArgumentException("Invalid page size");
        return limit;
    }

    private static ResponseEntity<?> outcome(IdempotentResult result) {
        return switch (result) {
            case IdempotentResult.Posted p -> ResponseEntity.status(201).body(p);
            case IdempotentResult.Rejected r -> ApiErrors.error(
                    r.reason() == IdempotentResult.Reason.ALREADY_REVERSED ? 409 : 422, r.reason().name());
        };
    }
}
