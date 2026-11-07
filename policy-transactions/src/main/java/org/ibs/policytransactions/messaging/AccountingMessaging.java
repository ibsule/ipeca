package org.ibs.policytransactions.messaging;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Declares the durable Accounting routes and bounded consumer retries. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "ipeca.messaging.enabled", havingValue = "true")
class AccountingMessaging {

    static final String EXCHANGE = "ipeca.accounting";
    static final String REQUEST_ROUTE = "posting.requested";
    static final String RESULT_ROUTE = "posting.result";
    static final String REQUEST_QUEUE = "ipeca.accounting.requests";
    static final String RESULT_QUEUE = "ipeca.policy.accounting-results";

    @Bean
    Declarables accountingRoutes() {
        DirectExchange exchange = new DirectExchange(EXCHANGE);
        Queue requests = queue(REQUEST_QUEUE);
        Queue results = queue(RESULT_QUEUE);
        return new Declarables(exchange, requests, results,
                QueueBuilder.durable(REQUEST_QUEUE + ".dead").build(),
                QueueBuilder.durable(RESULT_QUEUE + ".dead").build(),
                BindingBuilder.bind(requests).to(exchange).with(REQUEST_ROUTE),
                BindingBuilder.bind(results).to(exchange).with(RESULT_ROUTE));
    }

    @Bean
    SimpleRabbitListenerContainerFactory accountingListenerFactory(ConnectionFactory connection) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        factory.setConnectionFactory(connection);
        factory.setPrefetchCount(1);
        factory.setMissingQueuesFatal(false);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(RetryInterceptorBuilder.stateless()
                .maxRetries(3)
                .backOffOptions(1000, 2, 8000)
                .recoverer(new RejectAndDontRequeueRecoverer())
                .build());
        return factory;
    }

    private static Queue queue(String name) {
        return QueueBuilder.durable(name)
                .deadLetterExchange("")
                .deadLetterRoutingKey(name + ".dead")
                .build();
    }
}
