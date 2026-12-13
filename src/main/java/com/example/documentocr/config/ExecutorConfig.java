package com.example.documentocr.config;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ExecutorConfig {
    @Bean(name = "analysisExecutor", destroyMethod = "shutdownNow")
    public ExecutorService analysisExecutor(AppProperties props) {
        int workers = props.execution().workers();
        int capacity = props.execution().queueCapacity();
        BlockingQueue<Runnable> queue = capacity == 0 ? new SynchronousQueue<>() : new ArrayBlockingQueue<>(capacity);
        return new ThreadPoolExecutor(workers, workers, 0L, TimeUnit.MILLISECONDS, queue,
                daemonThreads("analysis-worker"), new ThreadPoolExecutor.AbortPolicy());
    }
    @Bean(name = "keepAliveScheduler", destroyMethod = "shutdownNow")
    public ScheduledExecutorService keepAliveScheduler() {
        ScheduledThreadPoolExecutor scheduler = new ScheduledThreadPoolExecutor(1, daemonThreads("sse-keepalive"));
        scheduler.setRemoveOnCancelPolicy(true);
        return scheduler;
    }
    private static ThreadFactory daemonThreads(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, prefix + "-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }
}