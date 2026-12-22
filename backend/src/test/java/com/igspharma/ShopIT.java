package com.igspharma;

import com.igspharma.catalog.CatalogDtos;
import com.igspharma.catalog.CatalogService;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.CatalogEnums.SaleMode;
import com.igspharma.common.api.ApiException;
import com.igspharma.common.api.ErrorCode;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.demo.DemoDataLoader;
import com.igspharma.iam.PermissionResolver;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.platform.currency.CurrencyDenomination;
import com.igspharma.platform.currency.TenantDenominationRepository;
import com.igspharma.pos.CashSessionService;
import com.igspharma.pos.ReadingService;
import com.igspharma.pos.SaleDtos;
import com.igspharma.pos.SaleService;
import com.igspharma.pos.SellerContext;
import com.igspharma.pos.domain.PosEnums.PaymentMethod;
import com.igspharma.pos.domain.PosEnums.SaleKind;
import com.igspharma.shop.PublicShopService;
import com.igspharma.shop.ShopService;
import com.igspharma.stock.StockDtos;
import com.igspharma.stock.StockService;
import com.igspharma.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Boutique en ligne : réglages, produits mis en ligne (jamais sur ordonnance), commande d'un client sans compte, suivi
 * par numéro + téléphone, « J'ai payé », traitement par la pharmacie puis encaissement à la caisse (prix promo en
 * remise, frais de livraison à prix libre sans le droit « modifier les prix »).
 */
class ShopIT extends IntegrationTest {

    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired PermissionResolver permissionResolver;
    @Autowired CatalogService catalog;
    @Autowired StockService stock;
    @Autowired SaleService sales;
    @Autowired ShopService shop;
    @Autowired PublicShopService publicShop;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;
    @Autowired CashSessionService sessions;
    @Autowired TenantDenominationRepository denominations;

    private <T> T as(Tenant t, SellerContext seller, Supplier<T> action) {
        return TenantContext.call(new TenantContext.State(t.getId(), t.getCode(), false,
                seller == null ? TenantContext.ActorType.SYSTEM : TenantContext.ActorType.USER,
                seller == null ? null : seller.userId(), seller == null ? "test" : seller.name()), action);
    }

    private SellerContext seller(Tenant t, String username) {
        return as(t, null, () -> new TransactionTemplate(txManager).execute(s -> {
            var u = users.findByUsernameIgnoreCase(username).orElseThrow();
            return new SellerContext(u.getId(), u.fullName(),
                    new HashSet<>(permissionResolver.effective(u, PermissionResolver.Channel.WEB)), "WEB", null);
        }));
    }

    private UUID product(Tenant t, String code, int boxes) {
        UUID id = as(t, null, () -> catalog.create(new CatalogDtos.ProductRequest("BTQ " + code, code, null, null, null,
                null, null, null, null, null, null, null, false, null, 3000L, 4500L, false, 1, null, null, 2, 10,
                true, null, List.of(), null)).id());
        if (boxes > 0) {
            as(t, null, () -> stock.receive(new StockDtos.ReceiptRequest(id, "L1", LocalDate.now().plusYears(1), boxes, 0, null,
                    null, MovementType.RECEIPT, null, null)));
        }
        return id;
    }

    @Test
    void customerOrdersOnlineThenPharmacyBillsIt() {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        SellerContext owner = seller(demo, "titulaire");
        SellerContext cashier = seller(demo, "caissier");
        assertThat(owner.has("shop:manage")).isTrue();
        assertThat(cashier.has("shop:orders")).isTrue();
        assertThat(cashier.has("shop:manage")).isFalse();
        String tag = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        UUID p = product(demo, "BTQ-P-" + tag, 10);
        UUID low = product(demo, "BTQ-L-" + tag, 2);
        UUID out = product(demo, "BTQ-O-" + tag, 0);
        UUID rx = product(demo, "BTQ-R-" + tag, 10);
        as(demo, null, () -> jdbc.update("update products set rx_required = true where id = ?", rx));

        // réglages : adresse du lien, livraison par quartier, Wave et espèces
        String slug = "pharmacie-test-" + tag;
        var s = as(demo, owner, () -> shop.save(null, new ShopService.SettingsRequest("Pharmacie Test " + tag.toUpperCase(), true,
                Map.of("delivery", true, "pickup", true, "fee", 1000, "freeFrom", 0, "cash", true, "wave", true, "om", false,
                        "zoneFees", List.of(Map.of("n", "Plateau", "fee", 1500), Map.of("n", "Médina", "fee", 1000)),
                        "theme", "pirate", "color", "rouge"), null)));
        assertThat(s.slug()).isEqualTo(slug);
        assertThat(s.open()).isTrue();
        assertThat(s.config().get("theme")).isEqualTo("moderne");
        assertThat(s.config().get("color")).isEqualTo("#1B475D");
        assertThatThrownBy(() -> as(demo, owner, () -> shop.save(null, new ShopService.SettingsRequest(null, null, null,
                "data:text/html;base64,PHNjcmlwdD4=")))).isInstanceOf(ApiException.class);

        // produits en ligne : prix promo, jamais un médicament sur ordonnance
        as(demo, owner, () -> shop.updateProduct(null, p, new ShopService.ProductRequest(true, 4000L, "Boîte de 30")));
        var bulk = as(demo, owner, () -> shop.publish(null, new ShopService.BulkRequest(List.of(low, out, rx), true)));
        assertThat(bulk.get("skipped")).isEqualTo(1L);
        assertThatThrownBy(() -> as(demo, owner, () -> shop.updateProduct(null, rx, new ShopService.ProductRequest(true, null, null))))
                .isInstanceOf(ApiException.class);
        var page = as(demo, owner, () -> shop.products(null, new ShopService.ProductQuery("BTQ-", "pub", null, null, false), 0, 50));
        assertThat(page.items()).extracting(ShopService.ShopProduct::id).contains(p, low, out).doesNotContain(rx);

        // page client (sans compte)
        Map<String, Object> pub = TenantContext.call(TenantContext.State.EMPTY, () -> publicShop.get(slug.toUpperCase()));
        @SuppressWarnings("unchecked") var items = (List<Map<String, Object>>) pub.get("items");
        var item = items.stream().filter(i -> p.equals(i.get("id"))).findFirst().orElseThrow();
        assertThat(item.get("price")).isEqualTo(4000L);
        assertThat(item.get("was")).isEqualTo(4500L);
        assertThat(item.get("av")).isEqualTo("ok");
        assertThat(items.stream().filter(i -> low.equals(i.get("id"))).findFirst().orElseThrow().get("av")).isEqualTo("low");
        assertThat(items.stream().filter(i -> out.equals(i.get("id"))).findFirst().orElseThrow().get("av")).isEqualTo("out");
        assertThat(items).noneMatch(i -> rx.equals(i.get("id")));
        assertThatThrownBy(() -> publicShop.get("inconnue-" + tag)).isInstanceOf(ApiException.class);

        String ip = "it-" + tag;
        var want = List.of(new PublicShopService.OrderItem(p.toString(), 2));
        // quartier obligatoire quand la livraison a des tarifs par quartier ; produit épuisé refusé
        assertThatThrownBy(() -> publicShop.order(slug, new PublicShopService.OrderRequest("Awa Ndiaye", "77 654 32 10",
                "Livraison", "Médina, rue 22 x 15", "", "Wave", null, want), ip))
                .isInstanceOf(ApiException.class).hasMessageContaining("quartier");
        assertThatThrownBy(() -> publicShop.order(slug, new PublicShopService.OrderRequest("Awa Ndiaye", "77 654 32 10",
                "Retrait", null, null, "Wave", null, List.of(new PublicShopService.OrderItem(out.toString(), 1))), ip))
                .isInstanceOf(ApiException.class).hasMessageContaining("plus disponible");
        var placed = publicShop.order(slug, new PublicShopService.OrderRequest("Awa Ndiaye", "77 654 32 10", "Livraison",
                "Médina, rue 22 x 15", "Plateau", "Wave", "Sonnez deux fois", want), ip);
        String number = (String) placed.get("id");
        assertThat(number).startsWith("BTQ-");
        assertThat(placed.get("sub")).isEqualTo(8000L);
        assertThat(placed.get("fee")).isEqualTo(1500L);
        assertThat(placed.get("total")).isEqualTo(9500L);

        // suivi : numéro + 6 derniers chiffres du téléphone
        assertThatThrownBy(() -> publicShop.track(slug, number, "000000", ip)).isInstanceOf(ApiException.class);
        assertThat(publicShop.track(slug, number.toLowerCase(), "+221 77 654 32 10", ip).get("status")).isEqualTo("Nouvelle");
        assertThat(publicShop.paid(slug, number, new PublicShopService.PaidSignal("776543210", "WV-123"), ip).get("paySig")).isNotNull();

        // côté pharmacie : la commande est dans « En cours », l'ordre des statuts est contrôlé
        @SuppressWarnings("unchecked") var list = (List<Map<String, Object>>) as(demo, cashier, () -> shop.orders("cours")).get("orders");
        var o = list.stream().filter(x -> number.equals(x.get("id"))).findFirst().orElseThrow();
        UUID oid = (UUID) o.get("uuid");
        assertThat(o.get("pay")).isEqualTo("Wave");
        assertThat(((Map<?, ?>) o.get("paySig")).get("ref")).isEqualTo("WV-123");
        assertThatThrownBy(() -> as(demo, cashier, () -> shop.setStatus(oid, new ShopService.StatusRequest("Livrée", null))))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> as(demo, cashier, () -> shop.setStatus(oid, new ShopService.StatusRequest("Retirée", null))))
                .isInstanceOf(ApiException.class);
        assertThat(as(demo, cashier, () -> shop.setStatus(oid, new ShopService.StatusRequest("Confirmée", null))).get("status"))
                .isEqualTo("Confirmée");

        // encaissement à la caisse par un caissier : prix catalogue + remise, livraison à prix libre
        var cart = as(demo, cashier, () -> shop.checkout(oid));
        @SuppressWarnings("unchecked") var lines = (List<Map<String, Object>>) cart.get("lines");
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).get("price")).isEqualTo(4500L);
        assertThat(lines.get(0).get("itemDiscount")).isEqualTo(1000L);
        @SuppressWarnings("unchecked") var fee = (Map<String, Object>) cart.get("fee");
        UUID feeProduct = (UUID) fee.get("productId");
        assertThat(as(demo, cashier, () -> shop.checkout(oid)).get("fee")).extracting(f -> ((Map<?, ?>) f).get("productId")).isEqualTo(feeProduct);
        List<CurrencyDenomination> notes = as(demo, null, () -> denominations.findEnabledForTenant(demo.getId()));
        var count = List.of(new CashSessionService.CountLineRequest(notes.stream().filter(d -> d.getValue() == 5000L)
                .findFirst().orElseThrow().getId(), 1));
        UUID opened = as(demo, cashier, () -> {
            try {
                sessions.current(cashier);
                return null;
            } catch (ApiException e) {
                return sessions.open(new CashSessionService.OpenRequest("MATIN", null, count), cashier).id();
            }
        });
        var sale = as(demo, cashier, () -> sales.complete(new SaleDtos.SaleRequest(UUID.randomUUID(), SaleKind.SALE, null,
                List.of(new SaleDtos.LineRequest(p, null, SaleMode.BOX, 2, null, null, 1000L),
                        new SaleDtos.LineRequest(feeProduct, null, SaleMode.BOX, 1, 1500L, null, null)),
                null, null, null, "Awa Ndiaye", null, null, null, null,
                List.of(new SaleDtos.PaymentRequest(PaymentMethod.WAVE, 9500, "WV-123")), null, null, null, null, null, null), cashier));
        assertThat(sale.total()).isEqualTo(9500);
        assertThat(sale.lines().get(1).unitPrice()).isEqualTo(1500);
        assertThat(sale.lines().get(1).listPrice()).isNull();

        if (opened != null) {
            as(demo, cashier, () -> sessions.close(opened, new CashSessionService.CloseRequest(count, List.of(
                    new ReadingService.ReadingRequest("TEMP_SALLE", new BigDecimal("24"), null),
                    new ReadingService.ReadingRequest("TEMP_FRIGO", new BigDecimal("5"), null),
                    new ReadingService.ReadingRequest("WOYOFAL", new BigDecimal("100"), null)), "Test boutique", null), cashier));
        }

        var billed = as(demo, cashier, () -> shop.linkSale(oid, new ShopService.SaleLink(sale.id())));
        assertThat(billed.get("bill")).isEqualTo(sale.number());
        assertThat(billed.get("paid")).isEqualTo(true);
        assertThatThrownBy(() -> as(demo, cashier, () -> shop.checkout(oid))).isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(as(demo, cashier, () -> shop.setStatus(oid, new ShopService.StatusRequest("Livrée", null))).get("status"))
                .isEqualTo("Livrée");
        assertThat(publicShop.track(slug, number, "776543210", ip).get("paid")).isEqualTo(true);

        // boutique fermée : plus de commande
        as(demo, owner, () -> shop.save(null, new ShopService.SettingsRequest(null, false, null, null)));
        assertThatThrownBy(() -> publicShop.order(slug, new PublicShopService.OrderRequest("Awa Ndiaye", "77 654 32 10",
                "Retrait", null, null, "Wave", null, want), ip)).isInstanceOf(ApiException.class).hasMessageContaining("pas de commandes");
    }

    /** Deux boutiques dans la même pharmacie : chacune ses produits, ses prix et ses commandes ; ajout d'une ligne entière. */
    @Test
    void severalShopsEachWithItsOwnProducts() {
        Tenant demo = tenants.findByCodeIgnoreCase(DemoDataLoader.DEMO_CODE).orElseThrow();
        SellerContext owner = seller(demo, "titulaire");
        String tag = UUID.randomUUID().toString().substring(0, 6).toLowerCase();
        UUID a = product(demo, "LIG-A-" + tag, 10);
        UUID b = product(demo, "LIG-B-" + tag, 0);
        UUID rx = product(demo, "LIG-R-" + tag, 10);
        UUID med = product(demo, "LIG-M-" + tag, 10);
        UUID narcotic = product(demo, "LIG-N-" + tag, 10);
        as(demo, null, () -> {
            jdbc.update("update products set rx_required = true where id = ?", rx);
            // « sans tableau » : vente libre, comme l'essentiel du catalogue ; la parapharmacie s'ajoute sans confirmation
            jdbc.update("update products set drug_schedule = 'ST', product_family = 'PARAPHARMACIE' where id in (?, ?)", a, b);
            jdbc.update("update products set drug_schedule = 'ST', product_family = 'MEDICAMENT' where id = ?", med);
            // reprise Pilltrack : ST y désignait un stupéfiant
            return jdbc.update("update products set drug_schedule = 'ST', legacy_ref = ? where id = ?", "pilltrack:code:" + tag, narcotic);
        });

        var baby = as(demo, owner, () -> shop.create(new ShopService.CreateRequest("Univers Bébé " + tag, null, null, true)));
        var twin = as(demo, owner, () -> shop.create(new ShopService.CreateRequest("Univers Bébé " + tag, "", baby.id(), true)));
        assertThat(baby.slug()).isEqualTo("univers-bebe-" + tag);
        assertThat(twin.slug()).isEqualTo("univers-bebe-" + tag + "-2");
        assertThat(baby.config().get("title")).isEqualTo("Univers Bébé " + tag);
        assertThatThrownBy(() -> as(demo, owner, () -> shop.create(new ShopService.CreateRequest("Autre", baby.slug(), null, null))))
                .isInstanceOf(ApiException.class).hasMessageContaining("déjà prise");

        // ligne : comptée d'abord, ajoutée ensuite, jamais les produits sur ordonnance
        var preview = as(demo, owner, () -> shop.addLine(baby.id(), new ShopService.LineRequest(tag, null, null, false, false, true)));
        assertThat(preview).containsEntry("matched", 2L).containsEntry("medicines", 1L).containsEntry("rx", 2L)
                .containsEntry("added", 0);
        assertThat(as(demo, owner, () -> shop.addLine(baby.id(), new ShopService.LineRequest(tag, null, null, false, true, true))))
                .containsEntry("matched", 3L);
        assertThatThrownBy(() -> as(demo, owner, () -> shop.updateProduct(baby.id(), narcotic,
                new ShopService.ProductRequest(true, null, null)))).isInstanceOf(ApiException.class);
        assertThat(as(demo, owner, () -> shop.addLine(baby.id(), new ShopService.LineRequest(tag, null, null, true, false, false))))
                .containsEntry("added", 1);
        assertThatThrownBy(() -> as(demo, owner, () -> shop.addLine(baby.id(), new ShopService.LineRequest(" ", null, null, true, false, false))))
                .isInstanceOf(ApiException.class);
        as(demo, owner, () -> shop.updateProduct(twin.id(), a, new ShopService.ProductRequest(true, 4000L, "Prix de la 2e boutique")));
        as(demo, owner, () -> shop.updateProduct(twin.id(), b, new ShopService.ProductRequest(true, null, null)));

        assertThat(prices(baby.slug())).containsExactlyInAnyOrderEntriesOf(Map.of(a, 4500L));
        assertThat(prices(twin.slug())).containsExactlyInAnyOrderEntriesOf(Map.of(a, 4000L, b, 4500L));

        // photo envoyée depuis la boutique : servie sur la page client de cette boutique seulement si le produit y est
        byte[] png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
        var withPhoto = as(demo, owner, () -> shop.setImage(twin.id(), b,
                new org.springframework.mock.web.MockMultipartFile("file", "b.png", "image/png", png)));
        assertThat(withPhoto.imageMediaId()).isNotNull();
        assertThat(publicShop.photo(twin.slug(), b).media().getId()).isEqualTo(withPhoto.imageMediaId());
        assertThatThrownBy(() -> publicShop.photo(baby.slug(), b)).isInstanceOf(ApiException.class);

        // numéros de commande suivis sur la pharmacie ; suivi dans la bonne boutique
        String ip = "it2-" + tag;
        var want = List.of(new PublicShopService.OrderItem(a.toString(), 1));
        var req = new PublicShopService.OrderRequest("Awa Ndiaye", "77 654 32 10", "Retrait", null, null, "Espèces", null, want);
        var o1 = publicShop.order(baby.slug(), req, ip);
        var o2 = publicShop.order(twin.slug(), req, ip);
        assertThat(o1.get("total")).isEqualTo(4500L);
        assertThat(o2.get("total")).isEqualTo(4000L);
        assertThat(o2.get("id")).isNotEqualTo(o1.get("id"));
        assertThatThrownBy(() -> publicShop.track(baby.slug(), (String) o2.get("id"), "776543210", ip)).isInstanceOf(ApiException.class);
        @SuppressWarnings("unchecked") var list = (List<Map<String, Object>>) as(demo, owner, () -> shop.orders("cours")).get("orders");
        assertThat(list.stream().filter(o -> o2.get("id").equals(o.get("id"))).findFirst().orElseThrow().get("shopId")).isEqualTo(twin.id());

        // suppression : refusée dès qu'il y a une commande
        assertThatThrownBy(() -> as(demo, owner, () -> {
            shop.delete(baby.id());
            return null;
        })).isInstanceOf(ApiException.class).hasMessageContaining("fermez-la");
        var empty = as(demo, owner, () -> shop.create(new ShopService.CreateRequest("Vide " + tag, null, null, false)));
        as(demo, owner, () -> {
            shop.delete(empty.id());
            return null;
        });
        assertThat(as(demo, owner, () -> shop.shops())).extracting(ShopService.ShopInfo::id).contains(baby.id(), twin.id()).doesNotContain(empty.id());
        as(demo, owner, () -> shop.save(baby.id(), new ShopService.SettingsRequest(null, false, null, null)));
        as(demo, owner, () -> shop.save(twin.id(), new ShopService.SettingsRequest(null, false, null, null)));
    }

    private Map<UUID, Object> prices(String slug) {
        @SuppressWarnings("unchecked") var items = (List<Map<String, Object>>) publicShop.get(slug).get("items");
        return items.stream().collect(java.util.stream.Collectors.toMap(i -> (UUID) i.get("id"), i -> i.get("price")));
    }
}
