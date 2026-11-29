package com.igspharma.pos;

import com.igspharma.config.AppProperties;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/** Signature courte des reçus (QR de vérification) : HMAC-SHA256 tronqué, non devinable. */
@Component
public class ReceiptSigner {

    private final byte[] key;
    private final String publicUrl;

    public ReceiptSigner(AppProperties props) {
        this.key = ("receipt:" + props.jwt().secret()).getBytes(StandardCharsets.UTF_8);
        this.publicUrl = props.publicUrl();
    }

    public String sign(UUID documentId) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(documentId.toString().getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 20);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public boolean verify(UUID documentId, String signature) {
        return signature != null && MessageDigest.isEqual(sign(documentId).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }

    /** URL encodée dans le QR du reçu. */
    public String verificationUrl(UUID saleId) {
        return publicUrl + "/verif/" + saleId + "?s=" + sign(saleId);
    }
}
