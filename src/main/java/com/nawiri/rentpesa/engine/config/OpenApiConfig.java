package com.nawiri.rentpesa.engine.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeIn;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.info.License;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.servers.Server;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

@Configuration
@OpenAPIDefinition(
        info = @Info(
                contact = @Contact(
                        name = "KilaKitu Engineering",
                        email = "support@kilakitu.co.ke"
                ),
                description = "OpenAPI documentation for the KilaKitu Engine API",
                title = "KilaKitu Engine API",
                version = "1.0",
                license = @License(
                        name = "Proprietary"
                )
        ),
        security = {
                @SecurityRequirement(
                        name = "bearerAuth"
                )
        }
)
@SecurityScheme(
        name = "bearerAuth",
        description = "JWT bearer authentication",
        scheme = "bearer",
        type = SecuritySchemeType.HTTP,
        bearerFormat = "JWT",
        in = SecuritySchemeIn.HEADER
)
public class OpenApiConfig {

    @Bean
    public OpenAPI customOpenAPI(
            @Value("${app.api-base-url:http://localhost:${server.port:8085}}") String apiBaseUrl
    ) {
        return new OpenAPI().servers(List.of(
                new Server().url("/").description("Current Server"),
                new Server().url(apiBaseUrl).description("Configured API Base URL")
        ));
    }
}
