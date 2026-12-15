package com.hotelflow;

import static org.assertj.core.api.Assertions.assertThat;

import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * Replace the provider only. Spring ChatClient, tool definitions, execution and billing stay real.
 */
final class ScriptedChatModel implements ChatModel {
    record Received(String model, String data, List<String> tools) {}

    final List<Received> received = new CopyOnWriteArrayList<>();
    final Queue<Supplier<ChatResponse>> script = new ConcurrentLinkedQueue<>();

    @Override
    public ChatResponse call(Prompt prompt) {
        assertThat(prompt.getInstructions()).hasSize(2);
        assertThat(prompt.getSystemMessage().getText().equals(AiSafety.SYSTEM)).isTrue();
        var options = (ToolCallingChatOptions) prompt.getOptions();
        assertThat(options.getInternalToolExecutionEnabled()).isFalse();
        var names =
                options.getToolCallbacks().stream()
                        .map(c -> c.getToolDefinition().name())
                        .sorted()
                        .toList();
        received.add(new Received(options.getModel(), prompt.getUserMessage().getText(), names));
        var action = script.poll();
        if (action == null) throw new AssertionError("Unexpected model call");
        return action.get();
    }

    void tool(String name, String args) {
        script.add(
                () ->
                        response(
                                AssistantMessage.builder()
                                        .content("")
                                        .toolCalls(
                                                List.of(
                                                        new AssistantMessage.ToolCall(
                                                                "test", "function", name, args)))
                                        .build()));
    }

    void answer(String source) {
        script.add(() -> answerMessage(source));
    }

    ChatResponse answerMessage(String source) {
        return response(
                new AssistantMessage(
                        """
{"answer":"운영 현황입니다.","summary":"근거를 확인하세요.","risks":[],"recommendations":[],"sourceIds":["%s"]}
"""
                                .formatted(source)));
    }

    ChatResponse response(AssistantMessage msg) {
        return new ChatResponse(
                List.of(new Generation(msg)),
                ChatResponseMetadata.builder().usage(new DefaultUsage(100, 12, 115)).build());
    }
}
