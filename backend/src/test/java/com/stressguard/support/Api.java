package com.stressguard.support;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A tiny HTTP client over MockMvc: the full Spring Security filter chain runs, as in production. */
public final class Api {

    public record Res(int status, String raw, JsonNode json, MockHttpServletResponse http) {
        public String code() {
            return json.path("code").asString();
        }

        public String text(String field) {
            return json.path(field).asString();
        }

        public String header(String name) {
            return http.getHeader(name);
        }
    }

    private final MockMvc mvc;
    private final JsonMapper mapper;

    public Api(MockMvc mvc, JsonMapper mapper) {
        this.mvc = mvc;
        this.mapper = mapper;
    }

    public Res get(String path, String token) {
        return send(HttpMethod.GET, path, null, token);
    }

    public Res post(String path, Object body, String token) {
        return send(HttpMethod.POST, path, body, token);
    }

    public Res put(String path, Object body, String token) {
        return send(HttpMethod.PUT, path, body, token);
    }

    public Res patch(String path, Object body, String token) {
        return send(HttpMethod.PATCH, path, body, token);
    }

    public Res delete(String path, String token) {
        return send(HttpMethod.DELETE, path, null, token);
    }

    public Res send(HttpMethod method, String path, Object body, String token, String... headerPairs) {
        try {
            MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, path);
            if (body != null) {
                request.contentType(MediaType.APPLICATION_JSON)
                        .content(body instanceof String s ? s : mapper.writeValueAsString(body));
            }
            if (token != null) {
                request.header("Authorization", "Bearer " + token);
            }
            for (int i = 0; i + 1 < headerPairs.length; i += 2) {
                request.header(headerPairs[i], headerPairs[i + 1]);
            }
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            String raw = response.getContentAsString(StandardCharsets.UTF_8);
            JsonNode json;
            try {
                json = raw.isBlank() ? mapper.createObjectNode() : mapper.readTree(raw);
            } catch (RuntimeException notJson) {
                json = mapper.createObjectNode();
            }
            return new Res(response.getStatus(), raw, json, response);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public Map<String, Object> map(Object... keyValues) {
        java.util.LinkedHashMap<String, Object> m = new java.util.LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }
}
