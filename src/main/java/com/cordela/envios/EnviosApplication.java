package com.cordela.envios;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;

@SpringBootApplication
@EnableScheduling
public class EnviosApplication {
    public static void main(String[] args) {
        SpringApplication.run(EnviosApplication.class, args);
    }

    @Bean(destroyMethod = "dispose")
    Scheduler jdbcScheduler() {
        return Schedulers.newBoundedElastic(4, 32, "jdbc-envios");
    }
}
