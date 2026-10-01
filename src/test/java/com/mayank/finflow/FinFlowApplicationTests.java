package com.mayank.finflow;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = "spring.kafka.listener.auto-startup=false")
class FinFlowApplicationTests {
    @Test
    void contextLoads() {
    }
}
