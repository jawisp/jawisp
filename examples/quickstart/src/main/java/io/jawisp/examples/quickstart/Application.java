package io.jawisp.examples.quickstart;

import io.jawisp.Jawisp;
import io.jawisp.http.Context;

import java.util.Map;

public class Application {

    static void homePage(Context ctx) {
        ctx.render("home.html", Map.of("name", "John Smith"));
    }

    static void getUser(Context ctx) {
        var id = ctx.pathParam("id");
        ctx.status(200).json("{\"userId\":\"" + id + "\", \"name\":\"John Smith\"}");
    }

    static void createUser(Context ctx) {
        var user = ctx.bodyAsClass(User.class);
        ctx.status(201).json(ctx.jsonMapper().toJsonString(user, User.class));
    }

    record User(long id, String name, int age) {}

    public static void main(String[] args) {
        Jawisp.build(config -> config
                .propertyFile("test.properties")
                .routes(route -> route
                        .get("/", Application::homePage)
                        .path("/api/v1/users", api -> api
                                .get(":id", Application::getUser)
                                .post("/", Application::createUser))
                        .error(404, ctx -> ctx.text("Generic 404 Error"))))
                .start();
    }
}
