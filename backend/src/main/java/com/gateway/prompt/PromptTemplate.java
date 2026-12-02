package com.gateway.prompt;

import com.gateway.common.error.GatewayException;
import com.gateway.provider.ChatMessage;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** The {@code {{variable}}} syntax of prompt templates. */
final class PromptTemplate {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(.*?)}}", Pattern.DOTALL);
    private static final Pattern VARIABLE_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]{0,63}");

    private PromptTemplate() {
    }

    /** The variables the messages use, in order of first use. A malformed placeholder is rejected. */
    static List<String> variables(List<ChatMessage> messages) {
        var names = new LinkedHashSet<String>();
        for (var message : messages) {
            var matcher = PLACEHOLDER.matcher(message.content());
            while (matcher.find()) {
                String name = matcher.group(1).strip();
                if (!VARIABLE_NAME.matcher(name).matches()) {
                    throw badRequest("invalid_template", "'" + matcher.group() + "' is not a valid placeholder. "
                            + "Use {{name}} with letters, digits and underscores.");
                }
                names.add(name);
            }
        }
        return List.copyOf(names);
    }

    /**
     * Fills every placeholder. Values are inserted as they are, so a value containing {@code {{x}}} is not
     * expanded again. Extra variables are ignored, so rolling back to a version that uses fewer still works.
     * Rendering stops with 413 beyond {@code maxCharacters}, because repeated placeholders multiply a value.
     */
    static List<ChatMessage> render(PromptVersion template, Map<String, String> values, int maxCharacters) {
        var missing = template.variables().stream().filter(name -> values.get(name) == null).toList();
        if (!missing.isEmpty()) {
            throw badRequest("missing_prompt_variables", "Missing prompt variables: " + String.join(", ", missing));
        }
        var rendered = new ArrayList<ChatMessage>();
        int remaining = maxCharacters;
        for (var message : template.messages()) {
            String content = fill(message.content(), values, remaining);
            remaining -= content.length();
            rendered.add(new ChatMessage(message.role(), content));
        }
        return rendered;
    }

    private static String fill(String content, Map<String, String> values, int maxCharacters) {
        var result = new StringBuilder();
        Matcher matcher = PLACEHOLDER.matcher(content);
        while (matcher.find()) {
            String value = values.get(matcher.group(1).strip());
            matcher.appendReplacement(result, Matcher.quoteReplacement(value));
            requireWithin(result.length(), maxCharacters);
        }
        matcher.appendTail(result);
        requireWithin(result.length(), maxCharacters);
        return result.toString();
    }

    private static void requireWithin(int length, int maxCharacters) {
        if (length > maxCharacters) {
            throw new GatewayException(HttpStatus.PAYLOAD_TOO_LARGE, "invalid_request_error", "request_too_large",
                    "The rendered prompt exceeds the gateway's size limit");
        }
    }

    private static GatewayException badRequest(String code, String message) {
        return new GatewayException(HttpStatus.BAD_REQUEST, "invalid_request_error", code, message);
    }
}
