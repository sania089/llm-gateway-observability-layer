package com.gateway.admin;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Describes the API at /v3/api-docs (JSON) and /swagger-ui.html; both bearer schemes are listed for "Authorize". */
@Configuration
class OpenApiConfig {

    private static final String GATEWAY_KEY = "gateway-key";
    private static final String ADMIN_KEY = "admin-key";

    @Bean
    OpenAPI gatewayOpenApi() {
        return new OpenAPI()
                .info(new Info().title("LLM Gateway API").version("v1")
                        .description("OpenAI-compatible proxy under /v1 (gateway API key) and management and "
                                + "dashboard endpoints under /admin/v1 (admin key)."))
                .components(new Components()
                        .addSecuritySchemes(GATEWAY_KEY, bearer("Gateway API key (gw-...)"))
                        .addSecuritySchemes(ADMIN_KEY, bearer("Value of GATEWAY_ADMIN_KEY")))
                .addSecurityItem(new SecurityRequirement().addList(ADMIN_KEY).addList(GATEWAY_KEY));
    }

    private static SecurityScheme bearer(String description) {
        return new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").description(description);
    }
}
