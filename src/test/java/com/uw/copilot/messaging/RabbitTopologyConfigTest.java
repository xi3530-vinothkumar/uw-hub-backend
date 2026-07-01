package com.uw.copilot.messaging;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit-level topology verification for RabbitTopologyConfig (ticket B1).
 *
 * No Spring Boot context, no RabbitMQ connection required — just the config class
 * itself is loaded so every bean is exercised without infrastructure.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = RabbitTopologyConfig.class)
class RabbitTopologyConfigTest {

    @Autowired RabbitTopologyConfig config;

    // -------------------------------------------------------------------------
    // Constants
    // -------------------------------------------------------------------------

    @Test
    void exchangeNameConstants() {
        assertEquals("uw.tasks", RabbitTopologyConfig.EX_TASKS);
        assertEquals("uw.retry", RabbitTopologyConfig.EX_RETRY);
        assertEquals("uw.dlx",   RabbitTopologyConfig.EX_DLX);
    }

    @Test
    void routingKeyConstants() {
        assertEquals("text",   RabbitTopologyConfig.RK_TEXT);
        assertEquals("vision", RabbitTopologyConfig.RK_VISION);
        assertEquals("result", RabbitTopologyConfig.RK_RESULT);
    }

    @Test
    void queueNameConstants() {
        assertEquals("queue.task.text",    RabbitTopologyConfig.Q_TASK_TEXT);
        assertEquals("queue.task.vision",  RabbitTopologyConfig.Q_TASK_VISION);
        assertEquals("queue.retry.text",   RabbitTopologyConfig.Q_RETRY_TEXT);
        assertEquals("queue.retry.vision", RabbitTopologyConfig.Q_RETRY_VISION);
        assertEquals("queue.dlq.text",     RabbitTopologyConfig.Q_DLQ_TEXT);
        assertEquals("queue.dlq.vision",   RabbitTopologyConfig.Q_DLQ_VISION);
        assertEquals("queue.result",       RabbitTopologyConfig.Q_RESULT);
        assertEquals("queue.dlq.result",   RabbitTopologyConfig.Q_DLQ_RESULT);
    }

    // -------------------------------------------------------------------------
    // Exchanges
    // -------------------------------------------------------------------------

    @Test
    void tasksExchangeIsDurableDirectExchange() {
        DirectExchange ex = config.tasksExchange();
        assertEquals(RabbitTopologyConfig.EX_TASKS, ex.getName());
        assertTrue(ex.isDurable());
        assertFalse(ex.isAutoDelete());
    }

    @Test
    void retryExchangeIsDurableDirectExchange() {
        DirectExchange ex = config.retryExchange();
        assertEquals(RabbitTopologyConfig.EX_RETRY, ex.getName());
        assertTrue(ex.isDurable());
        assertFalse(ex.isAutoDelete());
    }

    @Test
    void dlxExchangeIsDurableDirectExchange() {
        DirectExchange ex = config.dlxExchange();
        assertEquals(RabbitTopologyConfig.EX_DLX, ex.getName());
        assertTrue(ex.isDurable());
        assertFalse(ex.isAutoDelete());
    }

    // -------------------------------------------------------------------------
    // Task queues
    // -------------------------------------------------------------------------

    @Test
    void taskTextQueueIsDurable() {
        Queue q = config.taskText();
        assertEquals(RabbitTopologyConfig.Q_TASK_TEXT, q.getName());
        assertTrue(q.isDurable());
        assertNull(q.getArguments().get("x-message-ttl"),
                "task text queue must have no TTL");
    }

    @Test
    void taskVisionQueueIsDurable() {
        Queue q = config.taskVision();
        assertEquals(RabbitTopologyConfig.Q_TASK_VISION, q.getName());
        assertTrue(q.isDurable());
        assertNull(q.getArguments().get("x-message-ttl"),
                "task vision queue must have no TTL");
    }

    // -------------------------------------------------------------------------
    // Retry queues — must have TTL and dead-letter args
    // -------------------------------------------------------------------------

    @Test
    void retryTextQueueHasCorrectTtlAndDeadLetter() {
        Queue q = config.retryText();
        assertEquals(RabbitTopologyConfig.Q_RETRY_TEXT, q.getName());
        assertTrue(q.isDurable());
        assertEquals(30_000, q.getArguments().get("x-message-ttl"),
                "retry.text TTL must be 30 000 ms");
        assertEquals(RabbitTopologyConfig.EX_TASKS,
                q.getArguments().get("x-dead-letter-exchange"),
                "retry.text dead-letter exchange must be uw.tasks");
        assertEquals(RabbitTopologyConfig.RK_TEXT,
                q.getArguments().get("x-dead-letter-routing-key"),
                "retry.text dead-letter routing key must be 'text'");
    }

    @Test
    void retryVisionQueueHasCorrectTtlAndDeadLetter() {
        Queue q = config.retryVision();
        assertEquals(RabbitTopologyConfig.Q_RETRY_VISION, q.getName());
        assertTrue(q.isDurable());
        assertEquals(30_000, q.getArguments().get("x-message-ttl"),
                "retry.vision TTL must be 30 000 ms");
        assertEquals(RabbitTopologyConfig.EX_TASKS,
                q.getArguments().get("x-dead-letter-exchange"),
                "retry.vision dead-letter exchange must be uw.tasks");
        assertEquals(RabbitTopologyConfig.RK_VISION,
                q.getArguments().get("x-dead-letter-routing-key"),
                "retry.vision dead-letter routing key must be 'vision'");
    }

    // -------------------------------------------------------------------------
    // DLQ queues
    // -------------------------------------------------------------------------

    @Test
    void dlqTextQueueIsDurableWithNoTtl() {
        Queue q = config.dlqText();
        assertEquals(RabbitTopologyConfig.Q_DLQ_TEXT, q.getName());
        assertTrue(q.isDurable());
        assertNull(q.getArguments().get("x-message-ttl"),
                "DLQ must not have a TTL — messages must persist for investigation");
    }

    @Test
    void dlqVisionQueueIsDurableWithNoTtl() {
        Queue q = config.dlqVision();
        assertEquals(RabbitTopologyConfig.Q_DLQ_VISION, q.getName());
        assertTrue(q.isDurable());
        assertNull(q.getArguments().get("x-message-ttl"));
    }

    // -------------------------------------------------------------------------
    // Result queues
    // -------------------------------------------------------------------------

    @Test
    void resultQueueIsDurable() {
        Queue q = config.result();
        assertEquals(RabbitTopologyConfig.Q_RESULT, q.getName());
        assertTrue(q.isDurable());
    }

    @Test
    void dlqResultQueueIsDurable() {
        Queue q = config.dlqResult();
        assertEquals(RabbitTopologyConfig.Q_DLQ_RESULT, q.getName());
        assertTrue(q.isDurable());
    }

    // -------------------------------------------------------------------------
    // Bindings — destination queue + exchange + routing key
    // -------------------------------------------------------------------------

    @Test
    void bindingTaskTextToTasksExchange() {
        Binding b = config.bTaskText();
        assertEquals(RabbitTopologyConfig.Q_TASK_TEXT, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_TASKS, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_TEXT, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingTaskVisionToTasksExchange() {
        Binding b = config.bTaskVision();
        assertEquals(RabbitTopologyConfig.Q_TASK_VISION, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_TASKS, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_VISION, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingResultToTasksExchange() {
        Binding b = config.bResult();
        assertEquals(RabbitTopologyConfig.Q_RESULT, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_TASKS, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_RESULT, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingRetryTextToRetryExchange() {
        Binding b = config.bRetryText();
        assertEquals(RabbitTopologyConfig.Q_RETRY_TEXT, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_RETRY, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_TEXT, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingRetryVisionToRetryExchange() {
        Binding b = config.bRetryVision();
        assertEquals(RabbitTopologyConfig.Q_RETRY_VISION, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_RETRY, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_VISION, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingDlqTextToDlxExchange() {
        Binding b = config.bDlqText();
        assertEquals(RabbitTopologyConfig.Q_DLQ_TEXT, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_DLX, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_TEXT, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingDlqVisionToDlxExchange() {
        Binding b = config.bDlqVision();
        assertEquals(RabbitTopologyConfig.Q_DLQ_VISION, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_DLX, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_VISION, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }

    @Test
    void bindingDlqResultToDlxExchange() {
        Binding b = config.bDlqResult();
        assertEquals(RabbitTopologyConfig.Q_DLQ_RESULT, b.getDestination());
        assertEquals(RabbitTopologyConfig.EX_DLX, b.getExchange());
        assertEquals(RabbitTopologyConfig.RK_RESULT, b.getRoutingKey());
        assertEquals(Binding.DestinationType.QUEUE, b.getDestinationType());
    }
}
