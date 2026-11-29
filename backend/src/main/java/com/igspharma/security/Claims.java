package com.igspharma.security;

/** Noms des claims JWT spécifiques à IGS. */
public final class Claims {
    public static final String TENANT_ID = "tid";
    public static final String TENANT_CODE = "tcode";
    public static final String PERMISSIONS = "perms";
    public static final String ROLES = "roles";
    public static final String CHANNEL = "ch";
    public static final String SESSION = "sid";
    public static final String NAME = "name";
    public static final String PLATFORM_ROLE = "prole";

    private Claims() {
    }
}
