package com.akshat.ledgercore.api;

import java.util.List;
import com.akshat.ledgercore.outbox.OutboxMonitor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/outbox")
class OutboxController {
    private final OutboxMonitor monitor;
    OutboxController(OutboxMonitor monitor) { this.monitor=monitor; }

    @GetMapping
    OutboxMonitor.Snapshot snapshot() { return monitor.snapshot(); }

    @GetMapping("/events")
    List<OutboxMonitor.Event> recent(@RequestParam(defaultValue="50") int limit) {
        return monitor.recent(limit);
    }
}
