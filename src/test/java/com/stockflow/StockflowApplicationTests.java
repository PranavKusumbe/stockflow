package com.stockflow;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {"stockflow.workers=false", "JWT_SECRET=isolated-test-only-secret-0000000000"})
class StockflowApplicationTests {

    @Test
    void contextLoads() {
    }

}
