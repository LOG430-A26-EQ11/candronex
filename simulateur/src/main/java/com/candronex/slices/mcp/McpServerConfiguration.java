package com.candronex.slices.mcp;

import com.candronex.slices.application.DroneOperations;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** Les outils MCP, façade de {@link DroneOperations}, servis en Streamable HTTP sur le profil {@code mcp}. */
@Configuration
@Profile("mcp")
public class McpServerConfiguration {

    @Bean
    ToolCallbackProvider candronexTools(DroneOperations operations, ObjectMapper json) {
        return MethodToolCallbackProvider.builder()
                .toolObjects(new CanDroneXTools(operations, json))
                .build();
    }
}
