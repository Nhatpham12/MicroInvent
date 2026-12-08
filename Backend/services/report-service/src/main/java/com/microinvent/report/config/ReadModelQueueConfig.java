package com.microinvent.report.config;

import com.microinvent.common.event.EventTypes;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Hàng đợi read model báo cáo (T36, W7): {@value #QUEUE} nhận export.exported, receipt.confirmed, rental.returned,
 * return.completed; tin lỗi dữ liệu vào
 * {@value #DLQ}.
 */
@Configuration
public class ReadModelQueueConfig {

    public static final String QUEUE = "report.read-model";
    public static final String DLQ = "report.read-model.dlq";

    @Bean
    public Queue readModelQueue() {
        return QueueBuilder.durable(QUEUE).deadLetterExchange("").deadLetterRoutingKey(DLQ).build();
    }

    @Bean
    public Queue readModelDeadLetterQueue() {
        return QueueBuilder.durable(DLQ).build();
    }

    @Bean
    public Binding readModelExportBinding(Queue readModelQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(readModelQueue).to(eventsExchange).with(EventTypes.EXPORT_EXPORTED);
    }

    @Bean
    public Binding readModelReceiptBinding(Queue readModelQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(readModelQueue).to(eventsExchange).with(EventTypes.RECEIPT_CONFIRMED);
    }

    @Bean
    public Binding readModelRentalReturnBinding(Queue readModelQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(readModelQueue).to(eventsExchange).with(EventTypes.RENTAL_RETURNED);
    }

    @Bean
    public Binding readModelSalesReturnBinding(Queue readModelQueue, TopicExchange eventsExchange) {
        return BindingBuilder.bind(readModelQueue).to(eventsExchange).with(EventTypes.RETURN_COMPLETED);
    }
}
