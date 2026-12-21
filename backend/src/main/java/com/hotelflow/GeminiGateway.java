package com.hotelflow;

import static com.hotelflow.AiRoutingPolicy.Route;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;

import jakarta.annotation.PreDestroy;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Component;

import java.util.*;

@Component
class GeminiGateway {
    private record Project(Client sdk, ChatClient chat) {}

    private final Map<Route, Project> projects = new EnumMap<>(Route.class);
    private final AiSettings settings;

    @Autowired
    GeminiGateway(
            AiSettings settings,
            @Value("${GEMINI_PAID_API_KEY:}") String paid,
            @Value("${GEMINI_FREE_API_KEY:}") String free) {
        this(settings, paid, free, HttpOptions.builder());
    }

    GeminiGateway(AiSettings settings, String paid, String free, HttpOptions.Builder http) {
        this.settings = settings;
        var options =
                http.timeout(15000).retryOptions(HttpRetryOptions.builder().attempts(1)).build();
        add(Route.PAID, paid.strip(), options);
        // Never treat a reused paid credential as a free project.
        if (!paid.strip().equals(free.strip())) add(Route.FREE, free.strip(), options);
    }

    private void add(Route route, String key, HttpOptions options) {
        if (key.isBlank()) return;
        var sdk = Client.builder().apiKey(key).vertexAI(false).httpOptions(options).build();
        var model =
                GoogleGenAiChatModel.builder()
                        .genAiClient(sdk)
                        .retryTemplate(RetryTemplate.builder().maxAttempts(1).build())
                        .toolExecutionEligibilityPredicate((optionsForCall, response) -> false)
                        .build();
        projects.put(route, new Project(sdk, ChatClient.create(model)));
    }

    Set<String> chatModels(Route route) {
        var config = com.google.genai.types.ListModelsConfig.builder().pageSize(100).build();
        var names = new HashSet<String>();
        for (var model : projects.get(route).sdk().models.list(config)) {
            var name = model.name().orElseThrow().replaceFirst("^models/", "");
            if (model.supportedActions().orElse(List.of()).contains("generateContent")
                    && chatModelId(name))
                names.add(name);
        }
        return names;
    }

    static boolean chatModelId(String id) {
        return id != null && id.length() <= 100
                && id.matches("gemini-(?:[0-9]+(?:[.][0-9]+)?-[a-z0-9-]{1,80}|[a-z]{2,40})")
                && !id.matches(".*-(tts|image|transcribe|robotics|computer-use|audio|live|latest|customtools)(-.*)?");
    }

    boolean enabled(Route route) {
        return client(route) != null;
    }

    ChatClient client(Route route) {
        var project = projects.get(route);
        return project == null ? null : project.chat();
    }

    // Exactly one SDK request. No recursive/automatic tool calls outside the budget guard.
    ChatResponse call(
            Route route, String model, String system, String data, List<ToolCallback> tools) {
        var options =
                GoogleGenAiChatOptions.builder()
                        .model(model)
                        .maxOutputTokens(settings.maxOutputTokens())
                        .candidateCount(1)
                        .internalToolExecutionEnabled(false)
                        .temperature(0.1)
                        .includeThoughts(false)
                        .includeExtendedUsageMetadata(true)
                        .toolCallbacks(tools);
        settings.modelAllowlist().stream()
                .filter(m -> m.route() == route && m.model().equals(model))
                .map(AiSettings.Model::thinkingLevel)
                .filter(Objects::nonNull)
                .findFirst()
                .ifPresent(options::thinkingLevel);
        return client(route)
                .prompt()
                .messages(new SystemMessage(system), new UserMessage(data))
                .options(options.build())
                .call()
                .chatResponse();
    }

    @PreDestroy
    void close() {
        projects.values().forEach(p -> p.sdk().close());
    }
}
