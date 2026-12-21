package com.example.rabbit;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/messages")
class MessageController {
    private final MessageStore store;

    MessageController(MessageStore store) {
        this.store = store;
    }

    @PostMapping(consumes = "text/plain")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Map<String, UUID> send(@RequestBody String body) {
        return Map.of("id", store.enqueue(body));
    }

    @GetMapping("/{id}")
    MessageStore.Status status(@PathVariable UUID id) {
        return store.status(id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}