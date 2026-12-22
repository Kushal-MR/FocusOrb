package com.kushal.focusorb.backend;

import com.kushal.focusorb.backend.device.DeviceCredentials;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class BackendApplication {

	public static void main(String[] args) {
		var options = new DefaultApplicationArguments(args);
		var names = options.getOptionValues("focusorb.register-device");
		if (names == null) {
			SpringApplication.run(BackendApplication.class, args);
			return;
		}
		if (names.size() != 1 || names.getFirst().isBlank()) {
			throw new IllegalArgumentException("Supply one --focusorb.register-device=<name>");
		}
		// Asking every time keeps a browser token from getting upload rights by accident.
		var scopes = options.getOptionValues("focusorb.device-scope");
		if (scopes == null || scopes.size() != 1) {
			throw new IllegalArgumentException("Supply one --focusorb.device-scope=upload, read or all");
		}
		var scope = DeviceCredentials.Scope.parse(scopes.getFirst());
		// Registration needs the same DataSource and Flyway migrations, but no HTTP listener.
		var app = new SpringApplication(BackendApplication.class);
		app.setWebApplicationType(WebApplicationType.NONE);
		try (var context = app.run(args)) {
			System.out.println(context.getBean(DeviceCredentials.class).register(names.getFirst(), scope));
		}
	}

}
