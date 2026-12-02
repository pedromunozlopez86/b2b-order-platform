package com.b2b.orders.processor.application.port.out;

@FunctionalInterface
public interface IdGenerator {
    String newId();
}
