package com.cordela.envios;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static com.cordela.envios.ShipmentEvent.Status.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DeliveryIntegrationTest {
    private static final EmbeddedPostgres postgres;
    private static final CrmSimulator crm;

    static {
        try {
            postgres = EmbeddedPostgres.start();
            crm = new CrmSimulator(0, 3500);
        } catch (IOException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "");
        registry.add("crm.base-url", () -> "http://localhost:" + crm.port());
        registry.add("crm.timeout-ms", () -> "1000");
        registry.add("crm.poll-ms", () -> "20");
        registry.add("crm.retry-delay-ms", () -> "50");
    }

    @LocalServerPort int port;
    @Autowired JdbcTemplate jdbc;

    private WebTestClient api() {
        return WebTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    private void register(String guide, UUID id, String state) {
        api().post().uri("/envios/{guide}/cambios", guide)
                .bodyValue(new EventController.Change(id, state))
                .exchange().expectStatus().isAccepted();
    }

    private ShipmentEvent event(UUID id) {
        return api().get().uri("/cambios/{id}", id).exchange().expectStatus().isOk()
                .expectBody(ShipmentEvent.class).returnResult().getResponseBody();
    }

    private void waitFor(UUID id, ShipmentEvent.Status status) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(event(id).status()).isEqualTo(status));
    }

    @AfterAll
    static void stop(@Autowired ScheduledAnnotationBeanPostProcessor scheduling) throws IOException {
        scheduling.destroy();
        crm.close();
        postgres.close();
    }

    @Test
    void concurrentDuplicatesAreRegisteredAndSentOnce() {
        String guide = "normal-duplicados";
        UUID id = UUID.randomUUID();
        WebClient client = WebClient.create("http://localhost:" + port);
        Mono<ShipmentEvent> request = Mono.defer(() -> client.post().uri("/envios/{guide}/cambios", guide)
                .bodyValue(new EventController.Change(id, "EN_CAMINO")).retrieve().bodyToMono(ShipmentEvent.class));
        var responses = Mono.zip(request, request).block(Duration.ofSeconds(10));
        assertThat(responses.getT1().id()).isEqualTo(responses.getT2().id());
        waitFor(id, CONFIRMED);
        assertThat(crm.requests(guide)).isEqualTo(1);
        assertThat(crm.applied(guide)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM shipment_events WHERE guide = ?", Long.class, guide))
                .isEqualTo(1L);
        api().post().uri("/envios/{guide}/cambios", guide)
                .bodyValue(new EventController.Change(id, "ENTREGADO"))
                .exchange().expectStatus().isEqualTo(409);
    }

    @Test
    void retriesOnlyAnExplicitNonApplication() {
        String guide = "reintento-seguro";
        UUID id = UUID.randomUUID();
        register(guide, id, "EN_CAMINO");
        waitFor(id, CONFIRMED);
        assertThat(event(id).attempts()).isEqualTo(2);
        assertThat(crm.requests(guide)).isEqualTo(2);
        assertThat(crm.applied(guide)).isEqualTo(1);
    }

    @Test
    void aLaterChangeWaitsForTheSuccessfulRetryOfAnEarlierVersion() {
        String guide = "reintento-orden";
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        register(guide, first, "EN_CAMINO");
        register(guide, second, "ENTREGADO");
        waitFor(second, CONFIRMED);
        assertThat(event(first).status()).isEqualTo(CONFIRMED);
        assertThat(event(first).version()).isEqualTo(1);
        assertThat(event(second).version()).isEqualTo(2);
        assertThat(event(first).attempts()).isEqualTo(2);
        assertThat(event(second).attempts()).isEqualTo(1);
        assertThat(crm.appliedBodies(guide)).hasSize(2);
        assertThat(crm.appliedBodies(guide).get(0)).contains(first.toString());
        assertThat(crm.appliedBodies(guide).get(1)).contains(second.toString());
    }

    @Test
    void unknownResultBlocksOnlyItsOwnGuide() {
        String guide = "incierto-respuesta";
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        register(guide, first, "EN_CAMINO");
        register(guide, second, "ENTREGADO");
        register("normal-otra-guia", other, "ENTREGADO");
        waitFor(first, UNCERTAIN);
        waitFor(other, CONFIRMED);
        assertThat(event(second).status()).isEqualTo(PENDING);
        assertThat(event(second).attempts()).isZero();
        assertThat(crm.requests(guide)).isEqualTo(1);
        assertThat(crm.applied(guide)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT current_state FROM shipments WHERE guide = ?", String.class, guide))
                .isEqualTo("ENTREGADO");
    }

    @Test
    void definitiveRejectionAndExhaustedRetriesArePersisted() {
        UUID rejected = UUID.randomUUID();
        UUID exhausted = UUID.randomUUID();
        register("rechazo-invalido", rejected, "NO_VALIDO");
        register("agotado-reintentos", exhausted, "ENTREGADO");
        waitFor(rejected, REJECTED);
        waitFor(exhausted, EXHAUSTED);
        assertThat(crm.requests("rechazo-invalido")).isEqualTo(1);
        assertThat(crm.requests("agotado-reintentos")).isEqualTo(3);
        assertThat(crm.applied("agotado-reintentos")).isZero();
    }
}
