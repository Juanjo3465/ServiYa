package com.parosurvivors.serviya.shared.cache;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.springframework.data.redis.cache.CacheStatistics;
import org.springframework.data.redis.cache.CacheStatisticsCollector;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.lang.Nullable;

/**
 * Decorador de {@link RedisCacheWriter} con un {@link CircuitBreaker} independiente ({@code "redis-cache"},
 * nunca compartido con {@code "redis-coord"}, F6-19).
 *
 * <p>Si {@code redis-cache} cae o supera el umbral de llamadas lentas, el breaker abre y corta en
 * &lt;1 ms lanzando {@code CallNotPermittedException}, que {@code GracefulCacheErrorHandler} absorbe
 * para degradar al origen sin pagar el command timeout por petición.</p>
 */
final class CircuitBreakingRedisCacheWriter implements RedisCacheWriter {

    private final RedisCacheWriter delegate;
    private final CircuitBreaker breaker;

    CircuitBreakingRedisCacheWriter(RedisCacheWriter delegate, CircuitBreaker breaker) {
        this.delegate = delegate;
        this.breaker = breaker;
    }

    @Override
    public void put(String name, byte[] key, byte[] value, @Nullable Duration ttl) {
        breaker.executeRunnable(() -> delegate.put(name, key, value, ttl));
    }

    @Override
    public CompletableFuture<Void> store(String name, byte[] key, byte[] value, @Nullable Duration ttl) {
        return breaker.executeSupplier(() -> delegate.store(name, key, value, ttl));
    }

    @Override
    @Nullable
    public byte[] get(String name, byte[] key) {
        return breaker.executeSupplier(() -> delegate.get(name, key));
    }

    @Override
    public CompletableFuture<byte[]> retrieve(String name, byte[] key, @Nullable Duration ttl) {
        return breaker.executeSupplier(() -> delegate.retrieve(name, key, ttl));
    }

    @Override
    @Nullable
    public byte[] putIfAbsent(String name, byte[] key, byte[] value, @Nullable Duration ttl) {
        return breaker.executeSupplier(() -> delegate.putIfAbsent(name, key, value, ttl));
    }

    @Override
    public void remove(String name, byte[] key) {
        breaker.executeRunnable(() -> delegate.remove(name, key));
    }

    @Override
    public void clean(String name, byte[] pattern) {
        breaker.executeRunnable(() -> delegate.clean(name, pattern));
    }

    @Override
    public void clearStatistics(String name) {
        delegate.clearStatistics(name);
    }

    @Override
    public RedisCacheWriter withStatisticsCollector(CacheStatisticsCollector cacheStatisticsCollector) {
        return new CircuitBreakingRedisCacheWriter(
                delegate.withStatisticsCollector(cacheStatisticsCollector), breaker);
    }

    @Override
    public CacheStatistics getCacheStatistics(String cacheName) {
        return delegate.getCacheStatistics(cacheName);
    }
}
