package com.gateway.routing;

import com.gateway.provider.ProviderClient;

/** One place a request can be sent: a model and the provider that serves it. */
public record Target(String model, ProviderClient provider) {
}
