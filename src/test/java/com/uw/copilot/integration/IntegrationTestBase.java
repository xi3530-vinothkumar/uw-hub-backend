package com.uw.copilot.integration;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;

import static com.uw.copilot.messaging.RabbitTopologyConfig.*;

/**
 * Singleton-container base for all Testcontainers integration tests.
 *
 * Containers are started ONCE via the static initializer when this class is first loaded
 * and remain alive until JVM shutdown (Testcontainers registers a shutdown hook). This
 * guarantees a stable port assignment so the Spring test-context cache always hits for
 * every subclass.
 *
 * RabbitMQ: creates user 'uw' with AMQP permissions on '/' vhost using withUser() +
 * withPermission(). Both run as 'rabbitmqadmin declare' commands inside the container
 * after the wait strategy fires. By the time start() returns the user is fully set up.
 *
 * Queue cleanup: @BeforeEach drains all task/result queues so tests cannot pick up
 * messages left by a previous test (cross-test contamination).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("integration")
public abstract class IntegrationTestBase {

    static final PostgreSQLContainer<?> POSTGRES;
    static final RabbitMQContainer RABBITMQ;

    static {
        POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16"))
            .withDatabaseName("uwcopilot")
            .withUsername("uw")
            .withPassword("uwpass")
            .withUrlParam("stringtype", "unspecified")
            .withStartupTimeout(Duration.ofSeconds(60));

        RABBITMQ = new RabbitMQContainer(DockerImageName.parse("rabbitmq:3-management"))
            // Create 'uw' user and grant full permissions on '/' vhost.
            // withUser() + withPermission() run as rabbitmqadmin commands inside
            // containerIsStarted(), AFTER the wait strategy fires, so start() does not
            // return until the user is ready for AMQP connections.
            .withUser("uw", "uwpass")
            .withPermission("/", "uw", ".*", ".*", ".*")
            .waitingFor(Wait.forLogMessage(".*Server startup complete.*", 1))
            .withStartupTimeout(Duration.ofSeconds(120));

        POSTGRES.start();
        RABBITMQ.start();
    }

    @Autowired
    private RabbitTemplate rabbitTemplate;

    /** Purge every task/result queue before each test to prevent cross-test contamination. */
    @BeforeEach
    void purgeQueues() {
        drainQueue(Q_TASK_TEXT);
        drainQueue(Q_TASK_VISION);
        drainQueue(Q_RESULT);
        drainQueue(Q_DLQ_TEXT);
        drainQueue(Q_DLQ_VISION);
    }

    private void drainQueue(String queueName) {
        while (rabbitTemplate.receive(queueName) != null) {
            // discard
        }
    }

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",      POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);

        registry.add("spring.rabbitmq.host",     RABBITMQ::getHost);
        registry.add("spring.rabbitmq.port",     RABBITMQ::getAmqpPort);
        registry.add("spring.rabbitmq.username", () -> "uw");
        registry.add("spring.rabbitmq.password", () -> "uwpass");
    }
}
