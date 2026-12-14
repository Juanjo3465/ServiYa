package com.parosurvivors.serviya.shared.events.infrastructure.outbox;

import com.parosurvivors.serviya.shared.contract.IntegrationEvents;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topología RabbitMQ del lado PRODUCTOR para los eventos de integración de dominio (CHAT-1): el
 * monolito publica solicitudes ({@code serviya.requests}) y usuarios ({@code serviya.users}) para que
 * el chat (y futuros consumidores) los reciba.
 *
 * <p>El monolito declara los exchanges que produce, igual que ya hace con {@code serviya.notifications}
 * ({@code NotificationMessagingConfig}). Son {@code topic}, durables y no auto-delete — idénticos a los
 * de {@code infra/rabbitmq/setup-topology.sh} (las declaraciones AMQP son idempotentes, así que ambos
 * pueden coexistir). Antes, esos exchanges solo los creaba ese script manual, que NO está cableado en
 * {@code docker-compose}: en un arranque normal no existían, el relay del outbox publicaba a un exchange
 * inexistente, el confirm fallaba y los eventos se acumulaban sin salir nunca del monolito.</p>
 *
 * <p>El monolito declara SOLO los exchanges (es el productor). Las colas, bindings y DLQ de cada
 * consumidor las declara el propio consumidor (p. ej. {@code chat-service.ChatMessagingConfig}). Un
 * evento publicado antes de que el consumidor haya enlazado su cola se descarta (topic exchange sin
 * binding que case); el backfill inicial de CHAT-1 cubre el histórico.</p>
 */
@Configuration
public class DomainEventMessagingConfig {

    @Bean
    TopicExchange requestsExchange() {
        return new TopicExchange(IntegrationEvents.REQUESTS_EXCHANGE, true, false);
    }

    @Bean
    TopicExchange usersExchange() {
        return new TopicExchange(IntegrationEvents.USERS_EXCHANGE, true, false);
    }
}
