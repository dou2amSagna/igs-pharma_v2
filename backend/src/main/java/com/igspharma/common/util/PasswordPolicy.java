package com.igspharma.common.util;

import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;

/** Règles minimales des mots de passe : 8 caractères, au moins une lettre et un chiffre. */
public final class PasswordPolicy {

    private PasswordPolicy() {
    }

    public static void check(String password) {
        if (password == null || password.length() < 8 || password.length() > 128
                || password.chars().noneMatch(Character::isLetter)
                || password.chars().noneMatch(Character::isDigit)) {
            throw new ApiException(ErrorCode.WEAK_PASSWORD,
                    "Le mot de passe doit contenir au moins 8 caractères, dont une lettre et un chiffre");
        }
    }

    public static void checkPin(String pin) {
        if (pin == null || !pin.matches("\\d{4,6}")) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "Le code PIN doit contenir 4 à 6 chiffres");
        }
    }
}
