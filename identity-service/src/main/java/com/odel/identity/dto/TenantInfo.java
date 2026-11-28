package com.odel.identity.dto;

import com.odel.common.security.StaffSignIn;

import java.util.UUID;

/** What identity-service needs to know about a university, from tenant-service (read by {@link com.odel.identity.client.TenantInfoClient}). */
public record TenantInfo(UUID id, String kind, String slug, String name, String shortName, String staffEmailDomain, String staffSignIn,
                         String status, String primaryColor, String accentColor, String logoUrl) {
    public boolean isPlatform() { return "PLATFORM".equals(kind); }

    /**
     * A university's staff sign-in method (the one the provider chose). The provider console signs in with email and
     * password instead (ConsoleAuthService); SignInService refuses Google and Microsoft there before reading this.
     */
    public StaffSignIn method() {
        return isPlatform() ? StaffSignIn.GOOGLE : StaffSignIn.orGoogle(staffSignIn);
    }
}
