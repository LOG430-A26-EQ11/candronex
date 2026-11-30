package com.candronex.slices.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Mise en forme des réponses MCP : un résumé Markdown, ou le même JSON que l'API REST. */
final class McpPages {

    private McpPages() {
    }

    static void confirm(boolean confirm, String action) {
        if (!confirm) {
            throw new IllegalArgumentException(
                    "Action non exécutée. " + action
                            + " Rappeler l'outil avec confirm=true seulement si l'utilisateur l'a demandé.");
        }
    }

    static String format(ObjectMapper json, String responseFormat, String markdown, Object structured) {
        String format = responseFormat == null || responseFormat.isBlank()
                ? "markdown"
                : responseFormat.trim().toLowerCase();
        if (format.equals("markdown")) {
            return markdown;
        }
        if (!format.equals("json")) {
            throw new IllegalArgumentException("response_format doit être \"markdown\" ou \"json\".");
        }
        try {
            return json.writerWithDefaultPrettyPrinter().writeValueAsString(structured);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Réponse JSON illisible", e);
        }
    }
}
