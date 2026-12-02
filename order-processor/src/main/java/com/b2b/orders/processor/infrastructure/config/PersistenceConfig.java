package com.b2b.orders.processor.infrastructure.config;

import com.b2b.orders.processor.infrastructure.kafka.EventJson;
import com.b2b.orders.processor.infrastructure.mongo.MongoIndexes;
import com.b2b.orders.processor.infrastructure.mongo.MongoOrderResultStore;
import com.mongodb.ReadConcern;
import com.mongodb.TransactionOptions;
import com.mongodb.WriteConcern;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.MongoDatabaseFactory;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@Configuration(proxyBeanMethods = false)
public class PersistenceConfig {

    /** Más que los 3 intentos de HTTP: bajo N consumidores concurrentes el WriteConflict es esperable y barato. */
    static final int MAX_TRANSACTION_ATTEMPTS = 5;

    @Bean
    MongoTransactionManager mongoTransactionManager(MongoDatabaseFactory factory) {
        return new MongoTransactionManager(factory, TransactionOptions.builder()
                .writeConcern(WriteConcern.MAJORITY)
                .readConcern(ReadConcern.MAJORITY)
                .build());
    }

    @Bean
    MongoOrderResultStore orderResultStore(MongoTemplate mongo, MongoTransactionManager txManager, EventJson json,
            ProcessorProperties props) {
        // Antes de que arranque el listener: las transacciones no pueden crear colecciones de forma segura.
        MongoIndexes.ensure(mongo);
        return new MongoOrderResultStore(mongo, new TransactionTemplate(txManager), json, props.topics().output(),
                MAX_TRANSACTION_ATTEMPTS);
    }
}
