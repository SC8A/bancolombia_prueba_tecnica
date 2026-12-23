package com.cordela.envios;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Scheduler;

@Component
public class Dispatcher {
    private static final Logger log = LoggerFactory.getLogger(Dispatcher.class);
    private final EventRepository repository;
    private final CrmClient crm;
    private final DeliveryPolicy policy;
    private final Scheduler jdbcScheduler;
    private volatile boolean ready;

    public Dispatcher(EventRepository repository, CrmClient crm, DeliveryPolicy policy, Scheduler jdbcScheduler) {
        this.repository = repository;
        this.crm = crm;
        this.policy = policy;
        this.jdbcScheduler = jdbcScheduler;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recover() {
        repository.recoverInterruptedAttempts();
        ready = true;
    }

    @Scheduled(fixedDelayString = "${crm.poll-ms}")
    public Mono<Void> dispatch() {
        return Mono.defer(() -> {
            if (!ready) return Mono.empty();
            return Mono.fromCallable(repository::claimNext).subscribeOn(jdbcScheduler)
                    .flatMap(Mono::justOrEmpty)
                    .flatMap(event -> crm.send(event).flatMap(result -> {
                        DeliveryPolicy.Decision decision = policy.decide(result.outcome(), event.attempts());
                        return Mono.fromRunnable(() -> repository.finish(event.id(), decision.status(),
                                        result.detail(), decision.delay())).subscribeOn(jdbcScheduler)
                                .doOnSuccess(ignored -> log.info("Evento {} guía {} intento {}: {}",
                                        event.id(), event.guide(), event.attempts(), decision.status()));
                    })).then();
        });
    }
}
