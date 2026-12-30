package io.jawisp.examples.quickstart;

import static org.junit.jupiter.api.Assertions.*;

import io.jawisp.http.Context;
import org.junit.jupiter.api.Test;

class ApplicationTest {

    @Test
    void testUserRecord() {
        Application.User user = new Application.User(1L, "Test User", 25);

        assertEquals(1L, user.id());
        assertEquals("Test User", user.name());
        assertEquals(25, user.age());
    }

    @Test
    void testUserRecordWithDifferentValues() {
        Application.User user = new Application.User(42L, "Alice Smith", 30);

        assertEquals(42L, user.id());
        assertEquals("Alice Smith", user.name());
        assertEquals(30, user.age());
    }

    @Test
    void testUserRecordEquality() {
        Application.User user1 = new Application.User(1L, "Test", 25);
        Application.User user2 = new Application.User(1L, "Test", 25);

        assertEquals(user1, user2);
        assertEquals(user1.hashCode(), user2.hashCode());
    }

    @Test
    void testApplicationClassExists() {
        // Just verify the class can be loaded and has a main method
        assertNotNull(Application.class);
        assertDoesNotThrow(() -> {
            var mainMethod = Application.class.getMethod(
                "main",
                String[].class
            );
            assertNotNull(mainMethod);
        });
    }

    @Test
    void testHandlerMethodsExist() throws NoSuchMethodException {
        // Verify that the handler methods exist and are accessible
        var homePageMethod = Application.class.getDeclaredMethod(
            "homePage",
            Context.class
        );
        var getUserMethod = Application.class.getDeclaredMethod(
            "getUser",
            Context.class
        );
        var createUserMethod = Application.class.getDeclaredMethod(
            "createUser",
            Context.class
        );

        assertNotNull(homePageMethod);
        assertNotNull(getUserMethod);
        assertNotNull(createUserMethod);
    }
}
