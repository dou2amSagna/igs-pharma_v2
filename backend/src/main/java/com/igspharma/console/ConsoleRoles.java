package com.igspharma.console;

/** Expressions d'autorisation des rôles de l'équipe backoffice. */
public final class ConsoleRoles {

    /** Création / configuration (super-admin, configurateur). */
    public static final String WRITE = "hasAnyAuthority('PLATFORM_SUPER_ADMIN','PLATFORM_CONFIGURATOR')";
    /** Abonnements (super-admin, configurateur, commercial). */
    public static final String SUBSCRIPTION = "hasAnyAuthority('PLATFORM_SUPER_ADMIN','PLATFORM_CONFIGURATOR','PLATFORM_SALES')";
    /** Comptes de l'équipe backoffice. */
    public static final String SUPER_ADMIN = "hasAuthority('PLATFORM_SUPER_ADMIN')";

    private ConsoleRoles() {
    }
}
