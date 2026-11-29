package com.igspharma.demo;

import com.igspharma.catalog.domain.CatalogEnums.CodeType;
import com.igspharma.catalog.domain.CatalogEnums.DrugSchedule;
import com.igspharma.catalog.domain.CatalogEnums.Location;
import com.igspharma.catalog.domain.CatalogEnums.MovementType;
import com.igspharma.catalog.domain.Product;
import com.igspharma.catalog.domain.ProductRepository;
import com.igspharma.catalog.domain.Shelf;
import com.igspharma.catalog.domain.ShelfRepository;
import com.igspharma.common.tenant.TenantContext;
import com.igspharma.config.AppProperties;
import com.igspharma.iam.Role;
import com.igspharma.iam.RoleRepository;
import com.igspharma.iam.User;
import com.igspharma.iam.UserRepository;
import com.igspharma.platform.tenant.Tenant;
import com.igspharma.platform.tenant.TenantAdminService;
import com.igspharma.platform.tenant.TenantDtos;
import com.igspharma.platform.tenant.TenantRepository;
import com.igspharma.reference.CatalogLoadService;
import com.igspharma.reference.domain.GlobalCategory;
import com.igspharma.reference.domain.GlobalCategoryRepository;
import com.igspharma.reference.domain.GlobalProduct;
import com.igspharma.reference.domain.GlobalProductCode;
import com.igspharma.reference.domain.GlobalProductRepository;
import com.igspharma.stock.StockService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Données de démonstration (développement, staging, prévisualisations) : pharmacie PH-DEMO,
 * un compte par profil (mot de passe {@code igs.demo.password}), catalogue de référence réduit,
 * articles en boîte / détail CH et lots (dont péremption proche et lot périmé).
 * Idempotent : rien n'est fait si PH-DEMO existe déjà.
 */
@Slf4j
@Component
@Order(3)
@RequiredArgsConstructor
public class DemoDataLoader implements ApplicationRunner {

    public static final String DEMO_CODE = "PH-DEMO";

    private final AppProperties props;
    private final TenantRepository tenants;
    private final TenantAdminService tenantAdmin;
    private final RoleRepository roles;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final GlobalProductRepository globalProducts;
    private final GlobalCategoryRepository globalCategories;
    private final CatalogLoadService loader;
    private final ProductRepository products;
    private final ShelfRepository shelves;
    private final StockService stock;
    private final PlatformTransactionManager txManager;
    private final com.igspharma.pos.AccountService accounts;

    private record Ref(String designation, String dci, String dosage, String form, String packaging, int units,
                       String retailUnit, String lab, DrugSchedule schedule, String category, long price,
                       Long retailPrice, String ean, String cip) {
    }

    private static final List<Ref> REFS = List.of(
            new Ref("Doliprane 1000 mg cp B/8", "Paracétamol", "1000 mg", "Comprimé", "B/8", 8, "plaquette", "Sanofi",
                    DrugSchedule.NONE, "R3", 1600, 650L, "3400936094931", "3609493"),
            new Ref("Efferalgan 500 mg cp eff B/16", "Paracétamol", "500 mg", "Comprimé effervescent", "B/16", 1, null,
                    "UPSA", DrugSchedule.NONE, "R3", 1500, null, "3400934998331", "3499833"),
            new Ref("Amoxicilline 500 mg gél B/12", "Amoxicilline", "500 mg", "Gélule", "B/12", 12, "gélule", "Denk",
                    DrugSchedule.A, "R1", 2500, 250L, "4031571076268", "8354393"),
            new Ref("Coartem 20/120 mg cp B/24", "Artéméther + Luméfantrine", "20 mg/120 mg", "Comprimé", "B/24", 4,
                    "plaquette", "Novartis", DrugSchedule.A, "R1", 3500, 950L, "7612797039032", "8019884"),
            new Ref("Oméprazole 20 mg gél B/14", "Oméprazole", "20 mg", "Gélule", "B/14", 1, null, "Biogaran",
                    DrugSchedule.C, "R2", 2000, null, "3400935928078", "3592807"),
            new Ref("Flagyl 250 mg cp B/20", "Métronidazole", "250 mg", "Comprimé", "B/20", 2, "plaquette", "Sanofi",
                    DrugSchedule.A, "R1", 1800, 950L, "3400930012637", "3001263"),
            new Ref("Sirop toux enfant 125 ml", "Carbocistéine", "2 %", "Sirop", "F/125ML", 1, null, "Arrow",
                    DrugSchedule.NONE, "R4", 2200, null, "3400949628711", "4962871"),
            new Ref("Vitamine C 500 mg cp B/30", "Acide ascorbique", "500 mg", "Comprimé", "B/30", 1, null, "Biofar",
                    DrugSchedule.NONE, "R3", 3000, null, "3760049895285", null),
            new Ref("SRO sachet", "Sels de réhydratation orale", null, "Sachet", "1 sachet", 1, null, "UNICEF",
                    DrugSchedule.NONE, "R8", 250, null, null, "8000001"),
            new Ref("Compresses stériles (10)", null, null, "Dispositif médical", "10 compresses", 1, null, "Labell",
                    DrugSchedule.NONE, "R22", 700, null, "3401560646856", null),
            new Ref("Thermomètre digital", null, null, "Dispositif médical", "1", 1, null, "Microlife",
                    DrugSchedule.NONE, "R19", 4500, null, "4719003001234", null));

    @Override
    public void run(ApplicationArguments args) {
        if (!props.demo().enabled()) {
            return;
        }
        if (tenants.findByCodeIgnoreCase(DEMO_CODE).isPresent()) {
            log.info("Données de démonstration déjà présentes ({})", DEMO_CODE);
            return;
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);
        TenantContext.run(TenantContext.system(null, null).withBypass(), () -> tx.executeWithoutResult(s -> seedReference()));
        var created = TenantContext.call(TenantContext.system(null, null), () -> tenantAdmin.create(
                new TenantDtos.CreateTenantRequest(DEMO_CODE,
                        new TenantDtos.TenantInfoRequest("Pharmacie du Plateau (démo)", "Pharmacie du Plateau SARL",
                                "004645", LocalDate.of(2015, 3, 1), "03845/MSAS/DPM", null, null,
                                "Avenue Léopold Sédar Senghor", "Dakar", "Dakar", "+221 33 800 00 00", null,
                                "contact@demo.igs-pharma.com", null, 14.6697, -17.4381),
                        "fr", "XOF", "Africa/Dakar", null, null, null,
                        new TenantDtos.SubscriptionRequest("DEMO", LocalDate.now().minusMonths(1),
                                LocalDate.now().plusYears(1), 0L, "Pharmacie de démonstration"),
                        new TenantDtos.OwnerRequest("titulaire", "Awa", "Diop", null, "+221 77 000 00 01"))));
        Tenant t = tenants.findById(created.tenant().id()).orElseThrow();
        tenantAdmin.activate(t.getId());
        TenantContext.run(new TenantContext.State(t.getId(), t.getCode(), false, TenantContext.ActorType.SYSTEM, null,
                "demo"), () -> tx.executeWithoutResult(s -> seedTenant()));
        log.info("Données de démonstration créées : pharmacie {} / comptes titulaire, assistant, caissier, comptable, "
                + "rh, stagiaire (mot de passe : igs.demo.password)", DEMO_CODE);
    }

    private void seedReference() {
        // Le catalogue de base (ReferenceCatalogSeeder) peut déjà être chargé : on n'ajoute que les fiches absentes.
        // La fiche de démonstration est toujours créée (le stock de démo la retrouve par sa désignation exacte),
        // mais sans les codes déjà portés par un article du catalogue IGS v1 (codes uniques).
        for (Ref r : REFS) {
            if (!globalProducts.findByDesignation(r.designation()).isEmpty()) {
                continue;
            }
            boolean eanFree = r.ean() != null && globalProducts.findByCode(r.ean()).isEmpty();
            boolean cipFree = r.cip() != null && globalProducts.findByCode(r.cip()).isEmpty();
            GlobalProduct g = new GlobalProduct();
            g.setDesignation(r.designation());
            g.setDci(r.dci());
            g.setDosage(r.dosage());
            g.setForm(r.form());
            g.setPackaging(r.packaging());
            g.setUnitsPerBox(r.units());
            g.setRetailUnitLabel(r.retailUnit());
            g.setLaboratory(r.lab());
            g.setDrugSchedule(r.schedule());
            g.setRxRequired(r.schedule() != DrugSchedule.NONE);
            g.setCategoryId(globalCategories.findByCodeIgnoreCase(r.category()).map(GlobalCategory::getId).orElse(null));
            g.setPublicPriceBox(r.price());
            g.setPublicPriceRetail(r.retailPrice());
            if (eanFree) {
                g.addCode(GlobalProductCode.of(CodeType.EAN, r.ean(), null));
            }
            if (cipFree) {
                g.addCode(GlobalProductCode.of(CodeType.CIP, r.cip(), null));
            }
            globalProducts.save(g);
        }
    }

    private void seedTenant() {
        String password = passwordEncoder.encode(props.demo().password());
        // Comptes de démonstration : un par profil
        createUser("assistant", "Moussa", "Ndiaye", "ASSISTANT", "MATIN", password);
        createUser("caissier", "Fatou", "Sow", "CAISSIER", "MATIN", password);
        createUser("caissier2", "Ibrahima", "Fall", "CAISSIER", "SOIR", password);
        createUser("comptable", "Aminata", "Ba", "COMPTABLE", null, password);
        createUser("rh", "Ousmane", "Gueye", "RH", null, password);
        createUser("stagiaire", "Khady", "Sarr", "STAGIAIRE", "MATIN", password);
        users.findByUsernameIgnoreCase("titulaire").ifPresent(u -> {
            u.setPasswordHash(password);
            u.setMustChangePassword(false);
            u.setTempPasswordExpiresAt(null);
            users.save(u);
        });
        // Rayons
        Shelf r1 = shelf("SV-A", "Salle de vente - étagère A", Location.SALES_FLOOR);
        Shelf r2 = shelf("SV-B", "Salle de vente - étagère B", Location.SALES_FLOOR);
        Shelf mag = shelf("MAG", "Magasin", Location.STOREROOM);
        // Catalogue
        loader.load(new CatalogLoadService.LoadRequest(null, null));
        LocalDate today = LocalDate.now();
        stockFor("Doliprane", r1, "L2401", today.plusMonths(14), 16, 1);
        stockFor("Doliprane", mag, "L2312", today.plusDays(40), 10, 0);
        stockFor("Efferalgan", r1, "E5512", today.plusMonths(22), 7, 0);
        stockFor("Amoxicilline", r2, "AMX2208", today.plusMonths(9), 5, 0);
        stockFor("Coartem", r2, "CO1127", today.plusDays(60), 4, 1);
        stockFor("Oméprazole", r2, "OM0428", today.plusMonths(18), 3, 0);
        stockFor("Flagyl", r2, "FL0627", today.plusMonths(7), 2, 0);
        stockFor("Sirop toux", r1, "ST1226", today.plusDays(25), 3, 0);
        stockFor("Vitamine C", r1, "VC1028", today.plusMonths(23), 5, 0);
        stockFor("SRO", mag, "SRO0727", today.plusMonths(8), 27, 0);
        stockFor("Compresses", mag, "CP0327", today.plusMonths(16), 46, 0);
        stockFor("Thermomètre", mag, null, null, 4, 0);
        stockFor("Vitamine C", mag, "VC0125", today.minusDays(10), 2, 0); // lot périmé
        // Seuils sur les seules fiches de démonstration (pas sur les ~6 400 articles du catalogue de base)
        java.util.Set<String> demoNames = new java.util.HashSet<>(REFS.stream().map(Ref::designation).toList());
        products.findAll().stream().filter(p -> demoNames.contains(p.getName())).forEach(p -> {
            p.setReorderMin(p.getName().startsWith("Flagyl") || p.getName().startsWith("Thermomètre") ? 5 : 2);
            p.setReorderMax(20);
            products.save(p);
        });
        // Caisse : client avec bon (moratoire) et tiers payant IPM avec un adhérent
        var client = accounts.saveCustomer(null, new com.igspharma.pos.AccountService.CustomerRequest(
                "Entreprise Sahel Services", "CLI-001", "+221 77 111 22 33", null, null, "Dakar",
                com.igspharma.pos.domain.PosEnums.CustomerKind.COMPANY, 50_000L, true, "Bons mensuels"), true);
        var ipm = accounts.savePayer(null, new com.igspharma.pos.AccountService.PayerRequest(
                "IPM Sahel", "IPM-SAHEL", com.igspharma.pos.domain.PosEnums.PayerKind.IPM, new java.math.BigDecimal("80"),
                "+221 33 820 00 00", null, "Dakar", true));
        accounts.saveMember(ipm.id(), null, new com.igspharma.pos.AccountService.MemberRequest(
                "Mamadou Diallo", "IPM-0001", "FAM-01", client.id(), null, today.plusYears(1), true));
    }

    private void createUser(String username, String first, String last, String roleCode, String team, String hash) {
        Role role = roles.findByCode(roleCode).orElseThrow();
        User u = new User();
        u.setUsername(username);
        u.setFirstName(first);
        u.setLastName(last);
        u.setTeam(team);
        u.setPasswordHash(hash);
        u.setMustChangePassword(false);
        u.setRoles(new java.util.HashSet<>(Set.of(role)));
        users.save(u);
    }

    private Shelf shelf(String code, String name, Location location) {
        Shelf s = new Shelf();
        s.setCode(code);
        s.setName(name);
        s.setLocation(location);
        return shelves.save(s);
    }

    private void stockFor(String namePrefix, Shelf shelf, String lot, LocalDate expiry, int boxes, int units) {
        // Fiche de démonstration exacte (le catalogue de base contient aussi des DOLIPRANE, COARTEM…)
        String designation = REFS.stream().map(Ref::designation).filter(d -> d.startsWith(namePrefix)).findFirst()
                .orElseThrow();
        Product p = products.findFirstByNameIgnoreCase(designation).orElseThrow();
        if (p.getShelfId() == null) {
            p.setShelfId(shelf.getId());
            products.save(p);
        }
        stock.receiveInternal(p, lot, expiry, boxes, p.isRetailEnabled() ? units : 0, null, "Laborex",
                MovementType.OPENING, "Stock de démonstration", "DEMO", null);
    }
}
