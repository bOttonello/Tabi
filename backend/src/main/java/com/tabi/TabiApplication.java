package com.tabi;

import com.tabi.http.ApiServer;

import java.nio.file.Path;

public class TabiApplication {
    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        Path staticRoot = Path.of("frontend").toAbsolutePath().normalize();

        ApiServer server = new ApiServer(staticRoot);
        server.start(port);

        System.out.println("Tabi running at http://localhost:" + port);
    }
}
