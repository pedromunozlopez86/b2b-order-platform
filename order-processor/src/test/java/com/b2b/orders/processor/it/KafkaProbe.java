package com.b2b.orders.processor.it;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;

/** Consumidor de prueba que acumula todo lo publicado en los tópicos observados. */
final class KafkaProbe implements AutoCloseable {

    private final KafkaConsumer<byte[], byte[]> consumer;
    private final List<ConsumerRecord<byte[], byte[]>> seen = new CopyOnWriteArrayList<>();
    private final Thread poller;
    private volatile boolean running = true;

    KafkaProbe(String bootstrapServers, List<String> topics) {
        consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers,
                ConsumerConfig.GROUP_ID_CONFIG, "it-probe-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                new ByteArrayDeserializer(), new ByteArrayDeserializer());
        consumer.subscribe(topics);
        poller = Thread.ofPlatform().daemon().name("kafka-probe").start(() -> {
            try {
                while (running) {
                    consumer.poll(Duration.ofMillis(200)).forEach(seen::add);
                }
            } catch (WakeupException ignored) {
                // cierre
            } finally {
                consumer.close();
            }
        });
    }

    List<ConsumerRecord<byte[], byte[]>> awaitRecords(String topic, String key, int count, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        List<ConsumerRecord<byte[], byte[]>> found;
        do {
            found = matching(topic, key);
            if (found.size() >= count) {
                return found;
            }
            sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("expected " + count + " record(s) on " + topic + " for key " + key + " but got "
                + found.size());
    }

    /** Espera un margen y devuelve lo que haya: para afirmar que algo NO se publicó. */
    List<ConsumerRecord<byte[], byte[]>> settle(String topic, String key, Duration wait) {
        sleep(wait.toMillis());
        return matching(topic, key);
    }

    private List<ConsumerRecord<byte[], byte[]>> matching(String topic, String key) {
        Predicate<ConsumerRecord<byte[], byte[]>> match = r -> r.topic().equals(topic) && r.key() != null
                && new String(r.key(), StandardCharsets.UTF_8).equals(key);
        return new ArrayList<>(seen.stream().filter(match).toList());
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        running = false;
        consumer.wakeup();
    }
}
