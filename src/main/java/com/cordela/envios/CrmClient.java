package com.cordela.envios;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

@Component
public class CrmClient {
    record Result(DeliveryPolicy.Outcome outcome, String detail) {}
    private final WebClient client;
    private final DeliveryPolicy policy;
    private final Duration timeout;

    public CrmClient(DeliveryPolicy policy,
                     @Value("${crm.base-url}") String url, @Value("${crm.timeout-ms}") long timeoutMs) {
        // The dispatcher is the only layer allowed to repeat an operation.
        this.client = WebClient.builder().baseUrl(url)
                .clientConnector(new ReactorClientHttpConnector(HttpClient.create().disableRetry(true)))
                .build();
        this.policy = policy;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    Mono<Result> send(ShipmentEvent event) {
        return client.post().uri("/changes/{guide}", event.guide())
                .bodyValue(new Change(event.id(), event.version(), event.state()))
                .exchangeToMono(response -> {
                    int code = response.statusCode().value();
                    String outcome = response.headers().asHttpHeaders().getFirst("X-CRM-Outcome");
                    return response.releaseBody().thenReturn(new Result(policy.classify(code, outcome), "HTTP " + code));
                })
                .timeout(timeout)
                .onErrorResume(error -> Mono.just(new Result(DeliveryPolicy.Outcome.UNKNOWN,
                        "Sin confirmación: " + error.getClass().getSimpleName())));
    }

    private record Change(java.util.UUID id, long version, String state) {}
}
