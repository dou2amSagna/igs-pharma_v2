package com.igspharma.catalog;

import com.igspharma.catalog.domain.Product;

import java.util.ArrayList;
import java.util.List;

/** Indicateur de complétude d'une fiche article (0 à 100) et liste des champs manquants. */
public final class Completeness {

    public record Result(int score, List<String> missing) {
    }

    private Completeness() {
    }

    public static Result of(Product p, boolean hasBarcode) {
        List<String> missing = new ArrayList<>();
        int total = 0;
        total++;
        if (!hasBarcode) {
            missing.add("barcode");
        }
        total++;
        if (blank(p.getDci())) {
            missing.add("dci");
        }
        total++;
        if (blank(p.getForm())) {
            missing.add("form");
        }
        total++;
        if (blank(p.getDosage())) {
            missing.add("dosage");
        }
        total++;
        if (blank(p.getPackaging())) {
            missing.add("packaging");
        }
        total++;
        if (blank(p.getLaboratory())) {
            missing.add("laboratory");
        }
        total++;
        if (p.getCategoryId() == null) {
            missing.add("categoryId");
        }
        total++;
        if (p.getSalePriceBox() <= 0) {
            missing.add("salePriceBox");
        }
        total++;
        if (p.getPurchasePriceBox() <= 0) {
            missing.add("purchasePriceBox");
        }
        total++;
        if (p.getImageMediaId() == null) {
            missing.add("image");
        }
        int score = Math.round(100f * (total - missing.size()) / total);
        return new Result(score, missing);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
