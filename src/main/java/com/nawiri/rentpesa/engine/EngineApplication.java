package com.nawiri.rentpesa.engine;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
// Needed for the daily review-request job. That job is off unless
// app.review-request.enabled is set, so enabling scheduling changes nothing on its own.
@EnableScheduling
public class EngineApplication {
	public static void main(String[] args) {
		applyPlatformPort();
		SpringApplication.run(EngineApplication.class, args);
	}

	/**
	 * Hosting platforms hand the app a port in PORT. Use it when it is a valid
	 * port and nobody passed -Dserver.port explicitly. A system property
	 * outranks SERVER_PORT from the environment, so PORT wins over a leftover
	 * SERVER_PORT. An invalid PORT is ignored with a warning, so the engine
	 * falls back to SERVER_PORT or 8085 rather than failing to boot.
	 */
	static void applyPlatformPort() {
		if (System.getProperty("server.port") != null) {
			return;
		}
		String raw = System.getenv("PORT");
		if (raw == null || raw.isBlank()) {
			return;
		}
		try {
			int port = Integer.parseInt(raw.trim());
			if (port >= 1 && port <= 65535) {
				System.setProperty("server.port", String.valueOf(port));
				return;
			}
		} catch (NumberFormatException ignored) {
			// fall through to the warning
		}
		System.err.println("Ignoring invalid PORT value; using SERVER_PORT or 8085 instead.");
	}
}
