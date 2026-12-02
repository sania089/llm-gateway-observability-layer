package com.gateway.prompt;

/** The exact prompt version a request was built from. */
public record PromptRef(String name, int version) {

    @Override
    public String toString() {
        return name + "@" + version;
    }
}
