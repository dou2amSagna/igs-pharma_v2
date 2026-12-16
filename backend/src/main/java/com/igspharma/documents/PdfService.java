package com.igspharma.documents;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;

/**
 * Génération de documents PDF à partir de modèles Thymeleaf (mode XML, donc XHTML bien formé) rendus
 * par OpenHTMLtoPDF. Les modèles par défaut sont dans {@code templates/pdf/} ; la bibliothèque de
 * modèles administrable depuis la console viendra en phase 5.
 */
@Slf4j
@Service
public class PdfService {

    private final SpringTemplateEngine engine;

    public PdfService() {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/pdf/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.XML);
        resolver.setCharacterEncoding("UTF-8");
        resolver.setCacheable(true);
        this.engine = new SpringTemplateEngine();
        this.engine.setTemplateResolver(resolver);
    }

    public String html(String template, Map<String, Object> model) {
        Context ctx = new Context(Locale.FRANCE);
        ctx.setVariables(model);
        return engine.process(template, ctx);
    }

    public byte[] render(String template, Map<String, Object> model) {
        return renderHtml(html(template, model), template);
    }

    /** Signature portée par tous les documents produits par IGS Pharma. */
    public static final String SIGNATURE = "Généré par IGS Pharma · igs-pharma.tech";

    /**
     * Ajoute la signature IGS Pharma : dans la marge basse de chaque page pour les documents A4 (à droite du numéro de
     * page), en dernière ligne pour un ticket. Sans balise de fin de corps, le document est rendu tel quel.
     */
    static String sign(String html) {
        int body = html.lastIndexOf("</body>");
        if (body < 0 || html.contains("data-igs-signature")) {
            return html;
        }
        int head = html.indexOf("</head>");
        if (html.contains("@bottom-center") && head >= 0) {
            String style = "<style data-igs-signature=\"1\">@page { @bottom-right { content: \"" + SIGNATURE
                    + "\"; font-size: 6.5pt; color: #8a94a0; font-family: Helvetica, Arial, sans-serif; } }</style>";
            return html.substring(0, head) + style + html.substring(head);
        }
        String line = "<div data-igs-signature=\"1\" style=\"margin-top: 2.5mm; text-align: center; font-size: 6.5pt; color: #777;"
                + " font-family: Helvetica, Arial, sans-serif;\">Généré par <b>IGS Pharma</b> · igs-pharma.tech</div>";
        return html.substring(0, body) + line + html.substring(body);
    }

    /** Rendu d'un XHTML déjà produit (signé IGS Pharma). */
    public byte[] renderHtml(String html, String name) {
        String template = name;
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PdfRendererBuilder builder = new PdfRendererBuilder();
            builder.useFastMode();
            builder.withHtmlContent(sign(html), "/");
            builder.toStream(out);
            builder.run();
            return out.toByteArray();
        } catch (Exception e) {
            log.error("Échec de génération du PDF {}", template, e);
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "Échec de génération du document");
        }
    }

    /** QR code en image PNG (data URI) pour intégration dans un document. */
    public static String qrDataUri(String content, int size) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size,
                    Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 1));
            BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
            for (int x = 0; x < size; x++) {
                for (int y = 0; y < size; y++) {
                    img.setRGB(x, y, matrix.get(x, y) ? 0x000000 : 0xFFFFFF);
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
        } catch (WriterException | IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String dataUri(String contentType, byte[] bytes) {
        return "data:" + contentType + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }
}
