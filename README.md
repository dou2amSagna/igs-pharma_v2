# IGS Pharma v2

Plateforme SaaS multi-pharmacies (Sénégal, XOF) : caisse, stock par lot (FEFO, vente en boîte ou au détail CH),
inventaires, tiers payant, finance, RH — avec une **console** pour l'équipe backoffice.

> Phases 0 à 4 livrées : socle et console, catalogue / stock / inventaire, caisse, achats / finance, **mobile et hors
> ligne** (pointage géolocalisé avec QR tournant, synchronisation et conflits), front Vue 3 + PWA.
> Décembre 2026 : parité avec IGS en ligne (stock rayon / réserve, contrôles et écarts, audit d'un produit, messagerie
> et appels audio / vidéo, cartes de visite, Mon espace, courrier, téléphones compteurs d'inventaire, audit financier,
> alertes WhatsApp automatiques, envoi des e-mails par l'API Brevo). Cahier des charges : `../IGS_v2_CAHIER_DES_CHARGES.md`.

## Démarrage rapide (local)

Prérequis : Docker Desktop. (Java 21 seulement pour développer le backend hors Docker.)

```bash
cp .env.example .env          # facultatif en local : les valeurs par défaut suffisent
docker compose up -d --build  # PostgreSQL, SeaweedFS (S3), Mailpit, API
```

| Service | URL |
|---|---|
| API | http://localhost:8094 |
| Swagger UI | http://localhost:8094/swagger-ui.html |
| OpenAPI (JSON) | http://localhost:8094/v3/api-docs/1-application et `/2-console` |
| Santé | http://localhost:8094/actuator/health |
| Boîte mail de test (Mailpit) | http://localhost:8026 |
| Stockage S3 (SeaweedFS) | http://localhost:8333 |

Les ports par défaut (5433, 8094, 1026, 8026) évitent les conflits avec d'autres projets ; ils se changent dans `.env`.

### Comptes de démonstration (`DEMO_DATA_ENABLED=true`)

| Espace | Identifiants |
|---|---|
| Console | `admin@igs-pharma.com` / `Admin@12345` |
| Pharmacie | code **`PH-DEMO`**, utilisateurs `titulaire`, `assistant`, `caissier`, `caissier2`, `comptable`, `rh`, `stagiaire` — mot de passe `demo1234` |

### Backend hors Docker (développement)

```bash
docker compose up -d postgres mailpit       # infrastructure seule
cd backend
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=8094   # profil dev (données de démo)
./mvnw verify                                # tests unitaires + intégration (Testcontainers, Docker requis)
```

### Tests de bout en bout

```bash
node scripts/smoke-test.mjs http://localhost:8094          # phase 0 : console, IAM, sessions, RLS, audit
node scripts/smoke-test-phase1.mjs http://localhost:8094   # phase 1 : catalogue, stock, inventaire, imports
node scripts/smoke-test-phase2.mjs http://localhost:8094   # phase 2 : caisse, paiements, IPM, avoirs, clôture, PDF
node scripts/smoke-test-phase3.mjs http://localhost:8094   # phase 3 : achats, BL, finance, bordereaux IPM, tableau de bord
node scripts/smoke-test-catalogue-base.mjs http://localhost:8094   # rayons et catalogue de base IGS v1, chargement d'une pharmacie
node scripts/smoke-test-phase4.mjs http://localhost:8094   # champs personnalisés, pointage QR + GPS, synchronisation hors ligne
node scripts/smoke-test-parite-pilltrack.mjs http://localhost:8094   # rapports, export complet, stats, lots bloqués, scanner mobile, pointage par code, charges récurrentes
node scripts/smoke-test-parite-igs-api.mjs http://localhost:8094      # rayon / réserve, écarts, audit produit, messagerie et appels, cartes, Mon espace, courrier, audit financier, WhatsApp, téléphones d'inventaire
```

### Qualité et sécurité (vérifiées à chaque build)

`./mvnw verify` exécute, en plus des scénarios métier :

| Garde-fou | Test |
|---|---|
| Toute table de pharmacie a la RLS et une policy `app_tenant_matches` ; toute nouvelle table est classée | `SchemaSecurityIT` |
| Tous les endpoints découverts automatiquement : 401 sans jeton, droit `@PreAuthorize` obligatoire, droits existants | `EndpointSecurityIT` |
| Chaque profil (titulaire, assistant, caissier, comptable, RH, stagiaire) reçoit exactement les lectures permises | `RoleMatrixIT` |
| Une pharmacie B ne lit ni ne modifie aucune donnée de A, sur tous les endpoints | `CrossTenantApiIT` |
| Dernier lot disputé, renvois hors ligne simultanés, numérotation continue | `ConcurrencyIT` |
| Règles d'architecture (contrôleurs, entités tenant, audit, socle) | `ArchitectureTest` |
| Configuration de production sûre (secrets, démo, cookies, MFA, CORS) | `ProductionSafetyCheckTest` |
| Toute table liée aux articles est prise en charge par la fusion de doublons | `ProductMergeIT` |
| Alertes de caisse envoyées en arrière-plan par l'API WhatsApp Business (faux serveur Graph) | `WhatsAppAlertIT` |

Rapport de couverture JaCoCo : `backend/target/site/jacoco/index.html` (seuils bloquants dans `pom.xml`).
La CI ajoute la pile Docker complète avec les 8 scénarios de bout en bout, gitleaks, Trivy et CodeQL.

### Reprise d'une pharmacie IGS v1

À partir de l'extraction MySQL (phpMyAdmin) de la pharmacie, d'abord en **contrôle à blanc** (rien n'est
enregistré, rapport des anomalies), puis avec `--apply` :

```bash
node scripts/v1/migrate-igs-v1.mjs http://localhost:8094 PH-XXXX chemin/pca3.sql --create "Pharmacie X"
node scripts/v1/migrate-igs-v1.mjs http://localhost:8094 PH-XXXX chemin/pca3.sql --apply
```

Sont repris : rayons propres de la pharmacie, fournisseurs, articles (prix, seuils, famille, détail CH, codes-barres,
lien avec le référentiel), stock d'ouverture (un lot par article, péremption du stock ou du dernier BL), clients et
soldes des bons, tiers payants et adhérents, historique mensuel des ventes. Les comptes utilisateurs sont listés pour
être recréés (mots de passe v1 non repris). Rejouable sans doublon.

### Catalogue et rayons de base (reprise IGS v1)

Le référentiel est livré avec **22 rayons de base** (R1 à R22, issus des rubriques IGS v1) et **8 819 fiches**
converties depuis IGS v1 (export du catalogue et extraction d'une pharmacie : codes-barres, CIP, codes des 4 grossistes,
famille de produit). Le catalogue est chargé une seule fois au premier démarrage (1 à 2 minutes ;
`REFERENCE_SEED_CATALOG=false` pour l'ignorer). La pharmacie de démonstration le reçoit en entier.

Pour régénérer le fichier à partir d'un nouvel export v1 :

```bash
node scripts/v1/convert-igs-v1-catalog.mjs ../article.csv ../rayon.csv out-v1 --dump ../pca3.sql
# out-v1/catalogue-base.csv -> backend/src/main/resources/reference/igs-v1/ (ou import console « référentiel »)
# out-v1/rapport.txt        -> anomalies à faire vérifier (prix, articles CH)
```

Le scénario de la phase 1 vérifie le stock initial de la démo : lancez-le sur une base fraîche
(`docker compose down -v`), avant toute vente. Le scénario de la phase 2 est rejouable ; il définit le PIN de
démonstration `2468` du titulaire pour les validations. Le scénario de la phase 3 est rejouable et s'appuie sur
l'IPM de démonstration.

## Front (Vue 3)

```bash
cd frontend
npm install
npm run dev        # http://localhost:5173, /api redirigé vers l'API Java (VITE_BACKEND, défaut http://localhost:8094)
npm run build      # frontend/dist
```

Connexion : identifiant pharmacie (ex. `PH-DEMO`), identifiant et mot de passe. Les écrans gardent le format
d'appel de la maquette ; `src/backend/routes/*` les traduit vers l'API Java. Une fonction non encore disponible
affiche « Cette fonction n'est pas encore disponible sur le serveur IGS Pharma v2 ».

## Organisation

```
igs-pharma_v2/
├─ backend/                Spring Boot 3.5 / Java 21 (monolithe modulaire)
│  └─ src/main/java/com/igspharma/
│     common/              contexte multi-tenant (RLS), erreurs ProblemDetail, persistance, traçage des requêtes
│     config/ security/    propriétés, OpenAPI, sécurité (JWT, cookies, TOTP)
│     platform/ console/   pharmacies, devises & coupures, identité visuelle, équipe backoffice, console
│     iam/                 utilisateurs, profils & droits, authentification, sessions
│     audit/ notification/ media/ device/
│     reference/           référentiel global (catalogue, catégories, fournisseurs, listes, propositions)
│     catalog/ stock/ inventory/ importexport/
│     pos/ purchasing/ finance/ hr/   caisse, achats, finance (dont audit financier), personnel
│     chat/ office/ whatsapp/         messagerie et appels, bureau (cartes, Mon espace, courrier), WhatsApp Business
│     demo/                données de démonstration
├─ frontend/               Vue 3 + Vite + Pinia (application de la pharmacie, PWA)
│  └─ src/backend/         traduction des appels des écrans vers l'API Java (/api/v1)
├─ deploy/                 images postgres (rôles) et SeaweedFS (clés S3)
├─ docs/                   architecture, déploiement Coolify, décisions (ADR)
├─ scripts/                tests de bout en bout
├─ docker-compose.yml      environnement complet (local et Coolify)
└─ .github/workflows/      CI (tests, image Docker GHCR, déploiement Coolify), release
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md) — multi-tenant, sécurité, sessions, journalisation, modèle de données
- [Déploiement Coolify](docs/DEPLOIEMENT-COOLIFY.md) — VPS IONOS / Hostinger, staging, prévisualisations, production
- [API](docs/API.md) — panorama des endpoints
- [Décisions d'architecture](docs/adr/)
