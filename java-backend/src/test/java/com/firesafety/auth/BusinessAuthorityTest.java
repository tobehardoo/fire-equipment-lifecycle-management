package com.firesafety.auth;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BusinessAuthorityTest {
    @Test
    void joinsTheBuildingAndActionOfEachGrantBeforeCombiningAssignments() {
        var authority = BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("request.view", false, false, 11L),
                new BusinessAuthority.Grant("request.view", false, false, 22L),
                new BusinessAuthority.Grant("request.approve", false, false, 22L)));

        assertThat(authority.scope("request.view").locationIds()).containsExactly(11L, 22L);
        assertThat(authority.allows("request.view", 11L)).isTrue();
        assertThat(authority.allows("request.approve", 11L)).isFalse();
        assertThat(authority.allows("request.approve", 22L)).isTrue();
        assertThat(authority.scope("facility.restore").restricted()).isTrue();
        assertThat(authority.scope("facility.restore").locationIds()).isEmpty();
    }

    @Test
    void separatesAPlatformGrantFromAnInstitutionWideBusinessGrant() {
        var authority = BusinessAuthority.fromGrants(List.of(
                new BusinessAuthority.Grant("system.manage", true, false, null),
                new BusinessAuthority.Grant("request.view", false, true, null),
                new BusinessAuthority.Grant("facility.approve", false, false, null)));

        assertThat(authority.allows("system.manage")).isTrue();
        assertThat(authority.allows("request.view", 11L)).isTrue();
        assertThat(authority.allows("facility.approve")).isFalse();
        assertThat(authority.allows("lobby.scene.publish")).isFalse();
    }
}
