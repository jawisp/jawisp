package io.jawisp.examples.quickstart;

import io.jawisp.config.Config;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApplicationConfigTest {

    @Test
    void testConfiguration() {
        Config config = new Config()
                .propertyFile("test.properties")
                .port(8082);

        assertNotNull(config);
        assertEquals(8082, config.port());
    }

    @Test
    void testDefaultPort() {
        Config config = new Config();
        
        // Default port should be 8080
        assertEquals(8080, config.port());
    }

    @Test
    void testCustomPort() {
        Config config = new Config().port(9090);
        
        assertEquals(9090, config.port());
    }
}