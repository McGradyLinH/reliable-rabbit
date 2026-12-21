package com.example.rabbit;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class RedissonConfig {
    @Bean(destroyMethod = "shutdown")
    RedissonClient redissonClient(@Value("${spring.data.redis.url:redis://localhost:6379}") String address) {
        var config = new Config();
        config.setLazyInitialization(true);
        config.useSingleServer().setAddress(address);
        return Redisson.create(config);
    }
}