package com.stressguard.shared.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class OpenApiConfig {

    @Bean
    OpenAPI stressGuardOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("StressGuard AI Enterprise - core API")
                        .version("0.1.0")
                        .description("Phase 3: accounts, organisations, branches, departments, people, roles and the audit log. "
                                + "This API holds no health or stress data yet. Sign in at /api/v1/auth/login and send the "
                                + "access token as 'Authorization: Bearer <token>'."))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }
}
