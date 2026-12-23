package com.cordela.envios;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

@RestController
public class EventController {
    private final EventRepository repository;
    private final Scheduler jdbcScheduler;

    public EventController(EventRepository repository, Scheduler jdbcScheduler) {
        this.repository = repository;
        this.jdbcScheduler = jdbcScheduler;
    }

    public record Change(UUID id, String state) {}

    @PostMapping("/envios/{guide}/cambios")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Mono<ShipmentEvent> register(@PathVariable String guide, @RequestBody Change request) {
        if (request.id() == null || request.state() == null || request.state().isBlank()
                || guide.isBlank() || guide.length() > 100 || request.state().length() > 100) {
            return Mono.error(new ResponseStatusException(HttpStatus.BAD_REQUEST, "Guía, ID y estado válidos requeridos"));
        }
        return Mono.fromCallable(() -> repository.register(request.id(), guide, request.state()))
                .subscribeOn(jdbcScheduler);
    }

    @GetMapping("/cambios/{id}")
    public Mono<ShipmentEvent> find(@PathVariable UUID id) {
        return Mono.fromCallable(() -> repository.find(id).orElseThrow(
                        () -> new ResponseStatusException(HttpStatus.NOT_FOUND)))
                .subscribeOn(jdbcScheduler);
    }
}
