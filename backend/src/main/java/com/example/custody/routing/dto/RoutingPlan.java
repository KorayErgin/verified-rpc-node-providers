package com.example.custody.routing.dto;

import com.example.custody.provider.entity.Provider;

import java.util.List;

public record RoutingPlan(String strategy, String reason, boolean failoverEnabled,
                          int minimumHealthyProviders, int eligibleProviderCount,
                          boolean insufficientHealthyProviders, List<Provider> candidates) {
}
