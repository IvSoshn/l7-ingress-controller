package ru.vsu.ingress.config;

import io.netty.channel.ChannelOption;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

import java.time.Duration;

/**
 * One pooled WebClient for all upstream calls. Creating a client per request (as the first
 * prototype did) defeats connection reuse and adds connection-setup latency to every call.
 */
@Configuration
public class WebClientConfig {
    @Bean
    public WebClient webClient(IngressProperties properties) {
        int maxBody = Math.max(256 * 1024, properties.getMaxBodyBytes());
        ConnectionProvider provider = ConnectionProvider.builder("ingress-pool")
                .maxConnections(500)
                .pendingAcquireMaxCount(2_000)
                .pendingAcquireTimeout(Duration.ofSeconds(5))
                .maxIdleTime(Duration.ofSeconds(30))
                .maxLifeTime(Duration.ofMinutes(5))
                .build();

        HttpClient httpClient = HttpClient.create(provider)
                .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, 2_000)
                .responseTimeout(Duration.ofSeconds(10))
                .compress(true)
                .followRedirect(false);

        ExchangeStrategies strategies = ExchangeStrategies.builder()
                .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(maxBody))
                .build();

        return WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .exchangeStrategies(strategies)
                .build();
    }
}
