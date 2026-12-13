package com.firesafety.auth;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Effective location scopes are keyed by action so a grant cannot widen a different action. */
public final class BusinessAuthority {
    static final String ATTRIBUTE = BusinessAuthority.class.getName();
    static final BusinessAuthority EMPTY = new BusinessAuthority(Map.of());
    private static final BusinessDataScope DENIED = new BusinessDataScope(true, List.of());

    private final Map<String, BusinessDataScope> scopes;

    private BusinessAuthority(Map<String, BusinessDataScope> scopes) {
        this.scopes = Map.copyOf(scopes);
    }

    public static BusinessAuthority current() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Object value = request == null ? null : request.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return value instanceof BusinessAuthority authority ? authority : EMPTY;
    }

    static BusinessAuthority fromGrants(List<Grant> grants) {
        Map<String, Set<Long>> locations = new TreeMap<>();
        Map<String, BusinessDataScope> result = new TreeMap<>();
        for (Grant grant : grants) {
            if (grant.platform() || grant.allBuildings()) {
                result.put(grant.permission(), BusinessDataScope.UNRESTRICTED);
            } else if (grant.locationId() != null) {
                locations.computeIfAbsent(grant.permission(), key -> new LinkedHashSet<>()).add(grant.locationId());
            }
        }
        locations.forEach((permission, ids) ->
                result.putIfAbsent(permission, new BusinessDataScope(true, List.copyOf(ids))));
        return new BusinessAuthority(result);
    }

    public boolean allows(String permission) {
        return scopes.containsKey(permission);
    }

    public boolean allows(String permission, Long locationId) {
        return scope(permission).allowsLocation(locationId);
    }

    public BusinessDataScope scope(String permission) {
        return scopes.getOrDefault(permission, DENIED);
    }

    public List<String> permissions() {
        return scopes.keySet().stream().sorted().toList();
    }

    public Map<String, BusinessDataScope> scopes() {
        return scopes;
    }

    /** Union of all location scopes across every permission held by this actor. */
    public BusinessDataScope unionScope() {
        if (scopes.isEmpty()) {
            return DENIED;
        }
        Set<Long> merged = new LinkedHashSet<>();
        for (BusinessDataScope s : scopes.values()) {
            if (!s.restricted()) {
                return BusinessDataScope.UNRESTRICTED;
            }
            merged.addAll(s.locationIds());
        }
        return new BusinessDataScope(true, List.copyOf(merged));
    }

    record Grant(String permission, boolean platform, boolean allBuildings, Long locationId) {
    }
}
