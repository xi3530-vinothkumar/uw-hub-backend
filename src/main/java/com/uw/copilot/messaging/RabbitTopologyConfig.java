package com.uw.copilot.messaging;

import org.springframework.amqp.core.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares the async pipeline topology on startup (see docs/HLD.md §8, docs/LLD.md §3,
 * ADR-0004, ADR-0010). Scaffolding for A1/B1 — B1 should verify and add tests.
 *
 * Flow: tasks -> uw.tasks (text|vision). On failure the worker republishes to uw.retry
 * (TTL, dead-letters back to uw.tasks). On exhaustion -> uw.dlx (dlq.*). Results -> queue.result.
 */
@Configuration
public class RabbitTopologyConfig {

    public static final String EX_TASKS  = "uw.tasks";
    public static final String EX_RETRY  = "uw.retry";
    public static final String EX_DLX    = "uw.dlx";

    public static final String RK_TEXT   = "text";
    public static final String RK_VISION = "vision";
    public static final String RK_RESULT = "result";

    public static final String Q_TASK_TEXT    = "queue.task.text";
    public static final String Q_TASK_VISION  = "queue.task.vision";
    public static final String Q_RETRY_TEXT   = "queue.retry.text";
    public static final String Q_RETRY_VISION = "queue.retry.vision";
    public static final String Q_DLQ_TEXT     = "queue.dlq.text";
    public static final String Q_DLQ_VISION   = "queue.dlq.vision";
    public static final String Q_RESULT       = "queue.result";
    public static final String Q_DLQ_RESULT   = "queue.dlq.result";

    private static final int RETRY_TTL_MS = 30_000;

    @Bean DirectExchange tasksExchange() { return new DirectExchange(EX_TASKS, true, false); }
    @Bean DirectExchange retryExchange() { return new DirectExchange(EX_RETRY, true, false); }
    @Bean DirectExchange dlxExchange()   { return new DirectExchange(EX_DLX, true, false); }

    @Bean Queue taskText()   { return QueueBuilder.durable(Q_TASK_TEXT).build(); }
    @Bean Queue taskVision() { return QueueBuilder.durable(Q_TASK_VISION).build(); }

    @Bean Queue retryText() {
        return QueueBuilder.durable(Q_RETRY_TEXT)
            .withArgument("x-message-ttl", RETRY_TTL_MS)
            .withArgument("x-dead-letter-exchange", EX_TASKS)
            .withArgument("x-dead-letter-routing-key", RK_TEXT)
            .build();
    }
    @Bean Queue retryVision() {
        return QueueBuilder.durable(Q_RETRY_VISION)
            .withArgument("x-message-ttl", RETRY_TTL_MS)
            .withArgument("x-dead-letter-exchange", EX_TASKS)
            .withArgument("x-dead-letter-routing-key", RK_VISION)
            .build();
    }

    @Bean Queue dlqText()   { return QueueBuilder.durable(Q_DLQ_TEXT).build(); }
    @Bean Queue dlqVision() { return QueueBuilder.durable(Q_DLQ_VISION).build(); }
    @Bean Queue result()    { return QueueBuilder.durable(Q_RESULT).build(); }
    @Bean Queue dlqResult() { return QueueBuilder.durable(Q_DLQ_RESULT).build(); }

    @Bean Binding bTaskText()    { return BindingBuilder.bind(taskText()).to(tasksExchange()).with(RK_TEXT); }
    @Bean Binding bTaskVision()  { return BindingBuilder.bind(taskVision()).to(tasksExchange()).with(RK_VISION); }
    @Bean Binding bResult()      { return BindingBuilder.bind(result()).to(tasksExchange()).with(RK_RESULT); }
    @Bean Binding bRetryText()   { return BindingBuilder.bind(retryText()).to(retryExchange()).with(RK_TEXT); }
    @Bean Binding bRetryVision() { return BindingBuilder.bind(retryVision()).to(retryExchange()).with(RK_VISION); }
    @Bean Binding bDlqText()     { return BindingBuilder.bind(dlqText()).to(dlxExchange()).with(RK_TEXT); }
    @Bean Binding bDlqVision()   { return BindingBuilder.bind(dlqVision()).to(dlxExchange()).with(RK_VISION); }
    @Bean Binding bDlqResult()   { return BindingBuilder.bind(dlqResult()).to(dlxExchange()).with(RK_RESULT); }
}
