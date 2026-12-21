package com.akshat.ledgercore.api;

import com.akshat.ledgercore.security.ApiPrincipal;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Browser discovers the verified role; no credentials or session are issued. */
@RestController
class SessionController {
    @GetMapping("/api/v1/session")
    ApiPrincipal session(@AuthenticationPrincipal ApiPrincipal principal) { return principal; }
}
