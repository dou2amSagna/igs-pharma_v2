package com.igspharma.common.api;

import org.springframework.http.HttpStatus;

/**
 * Codes d'erreur métier renvoyés par l'API (champ {@code code} du ProblemDetail).
 * Le front traduit ces codes dans la langue de l'utilisateur.
 */
public enum ErrorCode {
    // Générique
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Données invalides"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Ressource introuvable"),
    CONFLICT(HttpStatus.CONFLICT, "Conflit avec l'état actuel"),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "La ressource a été modifiée entre-temps"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "Action non autorisée"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "Authentification requise"),
    /** Trop d'essais depuis le même appareil (page publique : commandes, suivi de commande). */
    TOO_MANY_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "Trop d'essais : réessayez plus tard"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Erreur interne"),
    BAD_FILE(HttpStatus.BAD_REQUEST, "Fichier illisible ou format non supporté"),
    /** Service extérieur (cartes, répartiteur Pharma ML) injoignable, en erreur ou qui refuse le message. */
    REMOTE_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "Service extérieur injoignable"),

    // Contexte / tenant
    TENANT_REQUIRED(HttpStatus.BAD_REQUEST, "Pharmacie non déterminée"),
    TENANT_NOT_FOUND(HttpStatus.NOT_FOUND, "Pharmacie introuvable"),
    TENANT_INACTIVE(HttpStatus.FORBIDDEN, "Pharmacie désactivée"),
    TENANT_CODE_TAKEN(HttpStatus.CONFLICT, "Code pharmacie déjà utilisé"),
    CURRENCY_LOCKED(HttpStatus.CONFLICT, "La devise ne peut plus être changée"),
    USER_LIMIT_REACHED(HttpStatus.CONFLICT, "Nombre maximal d'utilisateurs atteint"),

    // Authentification
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Identifiants incorrects"),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "Compte temporairement verrouillé"),
    ACCOUNT_SUSPENDED(HttpStatus.FORBIDDEN, "Compte suspendu"),
    TEMP_PASSWORD_EXPIRED(HttpStatus.UNAUTHORIZED, "Mot de passe provisoire expiré"),
    PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN, "Changement de mot de passe obligatoire"),
    WEAK_PASSWORD(HttpStatus.BAD_REQUEST, "Mot de passe trop faible"),
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Session expirée"),
    REFRESH_TOKEN_REUSED(HttpStatus.UNAUTHORIZED, "Session révoquée (réutilisation détectée)"),
    TOTP_REQUIRED(HttpStatus.UNAUTHORIZED, "Code de double authentification requis"),
    TOTP_INVALID(HttpStatus.UNAUTHORIZED, "Code de double authentification invalide"),
    PIN_INVALID(HttpStatus.UNAUTHORIZED, "Code PIN invalide"),
    PIN_NOT_SET(HttpStatus.BAD_REQUEST, "Aucun code PIN défini"),
    APPROVER_NOT_ALLOWED(HttpStatus.FORBIDDEN, "Ce responsable n'a pas le droit requis"),

    // Utilisateurs / droits
    USERNAME_TAKEN(HttpStatus.CONFLICT, "Identifiant déjà utilisé"),
    ROLE_NOT_FOUND(HttpStatus.NOT_FOUND, "Profil introuvable"),
    SELF_LOCKOUT(HttpStatus.CONFLICT, "Impossible de retirer son propre profil titulaire"),

    // Appareils
    ENROLLMENT_INVALID(HttpStatus.BAD_REQUEST, "Code d'enregistrement invalide ou expiré"),

    // Catalogue / stock
    BARCODE_TAKEN(HttpStatus.CONFLICT, "Code-barres déjà attribué à un autre article"),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Article introuvable"),
    STOCK_INSUFFICIENT(HttpStatus.CONFLICT, "Stock insuffisant"),
    BATCH_EXPIRED(HttpStatus.CONFLICT, "Lot périmé"),
    RETAIL_NOT_ENABLED(HttpStatus.CONFLICT, "Vente au détail non activée pour cet article"),
    /** Une boîte entamée de l'article n'est pas finie : en ouvrir une autre demande une confirmation. */
    OPENED_BOX_PENDING(HttpStatus.CONFLICT, "Une boîte entamée n'est pas encore finie"),
    INVENTORY_NOT_OPEN(HttpStatus.CONFLICT, "Inventaire non ouvert"),
    INVENTORY_STATE(HttpStatus.CONFLICT, "Opération impossible dans l'état actuel de l'inventaire"),
    /** Articles comptés deux fois (même lot, même date, même quantité) : à retirer ou confirmer avant la validation. */
    INVENTORY_DUPLICATES(HttpStatus.CONFLICT, "Comptages en double à vérifier avant la validation"),
    /** Contrôle de stock à plusieurs : produit déjà compté par un autre compteur (remplacer ou ajouter, à choisir). */
    ALREADY_COUNTED(HttpStatus.CONFLICT, "Produit déjà compté par un autre compteur"),
    IMPORT_NOT_FOUND(HttpStatus.NOT_FOUND, "Import introuvable"),
    PRODUCT_INACTIVE(HttpStatus.CONFLICT, "Article inactif"),
    PRODUCT_UNIT_SETUP_REQUIRED(HttpStatus.CONFLICT, "Unités par boîte à configurer sur la fiche avant de vendre cet article"),

    // Caisse
    CASH_SESSION_REQUIRED(HttpStatus.CONFLICT, "Aucune session de caisse ouverte"),
    CASH_SESSION_ALREADY_OPEN(HttpStatus.CONFLICT, "Une session de caisse est déjà ouverte"),
    CASH_SESSION_STATE(HttpStatus.CONFLICT, "Opération impossible dans l'état actuel de la session"),
    CASH_DIFFERENCE_REASON_REQUIRED(HttpStatus.BAD_REQUEST, "Justification de l'écart de caisse obligatoire"),
    READING_REQUIRED(HttpStatus.BAD_REQUEST, "Relevé obligatoire manquant"),
    PAYMENT_MISMATCH(HttpStatus.BAD_REQUEST, "Le total des paiements ne correspond pas au montant dû"),
    DISCOUNT_LIMIT(HttpStatus.FORBIDDEN, "Remise supérieure au plafond autorisé"),
    APPROVAL_REQUIRED(HttpStatus.FORBIDDEN, "Validation d'un responsable requise"),
    APPROVAL_INVALID(HttpStatus.FORBIDDEN, "Validation du responsable invalide ou expirée"),
    PRESCRIPTION_REQUIRED(HttpStatus.BAD_REQUEST, "Vérification de l'ordonnance obligatoire"),
    RX_REGISTER_INCOMPLETE(HttpStatus.BAD_REQUEST, "Ordonnancier : nom du patient et prescripteur obligatoires pour un stupéfiant"),
    CREDIT_LIMIT(HttpStatus.FORBIDDEN, "Plafond de crédit dépassé"),
    CUSTOMER_REQUIRED(HttpStatus.BAD_REQUEST, "Client obligatoire pour une vente à crédit"),
    SALE_STATE(HttpStatus.CONFLICT, "Opération impossible dans l'état actuel de la vente"),
    RETURN_EXCEEDS_SALE(HttpStatus.BAD_REQUEST, "Quantité retournée supérieure à la quantité vendue"),
    // Mobile, pointage et hors ligne
    ATTENDANCE_QR_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "QR de pointage invalide ou expiré : scanner le QR affiché sur la caisse principale"),
    ATTENDANCE_DEVICE_NOT_REFERENCE(HttpStatus.FORBIDDEN, "Le QR de pointage s'affiche uniquement sur la caisse principale"),
    ATTENDANCE_SEQUENCE(HttpStatus.CONFLICT, "Pointage incohérent (arrivée et départ doivent alterner)"),
    ATTENDANCE_OUT_OF_ZONE(HttpStatus.FORBIDDEN, "Vous êtes trop loin pour pointer : il faut être dans la pharmacie pour pouvoir pointer"),
    ATTENDANCE_POSITION_REQUIRED(HttpStatus.UNPROCESSABLE_ENTITY, "Pointage refusé : la position du téléphone est obligatoire"),
    OFFLINE_TOO_OLD(HttpStatus.CONFLICT, "Opération hors ligne trop ancienne : validation d'un responsable requise"),
    OFFLINE_LIMIT(HttpStatus.CONFLICT, "Montant supérieur au plafond de vente hors ligne du profil"),
    SYNC_STATE(HttpStatus.CONFLICT, "Opération de synchronisation déjà résolue"),
    // Approvisionnement
    PURCHASE_STATE(HttpStatus.CONFLICT, "Opération impossible dans l'état actuel du document"),
    EXCHANGE_PROFILE_MISSING(HttpStatus.CONFLICT, "Aucun profil d'échange actif pour ce fournisseur"),
    UNMAPPED_CODES(HttpStatus.CONFLICT, "Des articles n'ont pas de code pour ce fournisseur"),
    DELIVERY_UNMATCHED(HttpStatus.CONFLICT, "Des lignes du BL ne sont rattachées à aucun article"),
    DELIVERY_DUPLICATE(HttpStatus.CONFLICT, "Ce BL du fournisseur a déjà été enregistré"),
    EXPIRY_REQUIRED(HttpStatus.BAD_REQUEST, "Date de péremption obligatoire"),
    FILE_UNREADABLE(HttpStatus.BAD_REQUEST, "Fichier illisible avec le profil du fournisseur");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
