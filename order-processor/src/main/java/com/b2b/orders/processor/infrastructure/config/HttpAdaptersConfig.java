package com.b2b.orders.processor.infrastructure.config;

import com.b2b.orders.processor.application.port.out.ProcessingMetrics;
import com.b2b.orders.processor.infrastructure.http.HttpClientCatalog;
import com.b2b.orders.processor.infrastructure.http.HttpProductCatalog;
import com.b2b.orders.processor.infrastructure.http.RetryingExecutor;
import java.net.http.HttpClient;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
public class HttpAdaptersConfig {

    @Bean
    RetryingExecutor retryingExecutor(ProcessorProperties properties, ProcessingMetrics metrics) {
        return new RetryingExecutor(properties.retry(), metrics, d -> Thread.sleep(d),
                () -> ThreadLocalRandom.current().nextDouble());
    }

    @Bean
    HttpClientCatalog clientCatalog(RestClient.Builder builder, ProcessorProperties properties, RetryingExecutor retry) {
        return new HttpClientCatalog(restClient(builder, properties.clients()), retry);
    }

    @Bean(destroyMethod = "close")
    HttpProductCatalog productCatalog(RestClient.Builder builder, ProcessorProperties properties, RetryingExecutor retry) {
        return new HttpProductCatalog(restClient(builder, properties.products()), retry,
                properties.products().maxParallelism());
    }

    /** Timeouts explícitos: sin ellos un servicio lento retiene el hilo y la partición indefinidamente. */
    static RestClient restClient(RestClient.Builder builder, ProcessorProperties.Endpoint endpoint) {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(endpoint.connectTimeout())
                .version(HttpClient.Version.HTTP_1_1)
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(endpoint.readTimeout());
        return builder.clone().baseUrl(endpoint.baseUrl()).requestFactory(factory).build();
    }
}
