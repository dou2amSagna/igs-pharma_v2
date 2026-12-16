-- ---------------------------------------------------------------------------------------------------------------------
-- Formats réels des extranets SODIPHARM, UBIPHARM et DUOPHARM (version 2 des profils d'échange, après la version 1
-- générique de V5). Relevés sur les fichiers des extranets en décembre 2026 :
--   SODIPHARM : BC « Charger un fichier CSV » (code produit;quantité), export des factures en CSV 9 colonnes,
--               bordereau de livraison PDF, facture PDF ;
--   UBIPHARM  : BC « Déposer votre fichier CSV/Excel » (cip;quantite), BL valorisé CSV / Excel / TXT d'une facture,
--               export Excel d'une commande extranet ;
--   DUOPHARM  : export CSV et PDF de « Mes bons de livraison » ; format du BC à confirmer sur l'extranet.
-- Les profils sont relus par les tests (ExchangeProfilesV2Test) : toute modification doit y rester valide.
-- La console publie les versions suivantes ; la version 1 reste consultable.
-- ---------------------------------------------------------------------------------------------------------------------

INSERT INTO supplier_exchange_profiles (id, supplier_id, version, active, config, notes, published_by)
SELECT gen_random_uuid(), s.id,
       (SELECT coalesce(max(p.version), 0) + 1 FROM supplier_exchange_profiles p WHERE p.supplier_id = s.id), true,
       $SODIPHARM$
{
  "order": {"separator": ";", "encoding": "UTF-8", "header": false, "codeType": "SUPPLIER",
            "codeFallback": ["CIP", "EAN"], "decimalComma": false, "trailingSeparator": true, "lineEnding": "LF",
            "columns": [{"header": "Code produit", "field": "CODE"}, {"header": "Quantité", "field": "QUANTITY"}]},
  "formats": [
    {"name": "Facture CSV (export 9 colonnes)", "kind": "TABLE", "header": false,
     "signature": "(?m)^\\d+;[^;\\n]*;\\d{6,14};\\d+(?:\\.\\d+)?;\\d+(?:\\.\\d+)?;\\d+(?:\\.\\d+)?;\\d+;\\d+;[A-Z0-9]+;?$",
     "columns": {"label": "#2", "code": "#3", "unitPrice": "#4", "publicPrice": "#5", "vatRate": "#6",
                 "quantity": "#7", "reference": "#9"}},
    {"name": "Bordereau de livraison PDF", "kind": "PDF",
     "signature": "(?s)^(?=.*SODIPHARM)(?=.*BORDEREAU DE LIVRAISON)",
     "linePattern": "^(?:\\S+ \\S+ \\. \\S*|\\. \\.) +(?<ordered>\\d+) +(?:[^\\w\\s]+ +[^\\w\\s]+ +)?(?<quantity>\\d+) (?<label>.+?) (?<code>\\d{7,13}) {2,}(?<gross>\\d+)(?: (?<vat>\\d+,\\d\\d))?(?: +\\d+,\\d+%(?: +\\d+)?)? +(?<price>\\d+)(?: +(?<public>\\d+))?(?: +\\S+)*$",
     "referencePattern": "BORDEREAU DE LIVRAISON N\\S*\\s+(?<ref>\\d{6,})",
     "datePattern": "(?m)^du (?<date>\\d{2}/\\d{2}/\\d{4})", "dateFormat": "dd/MM/yyyy"},
    {"name": "Facture PDF", "kind": "PDF",
     "signature": "(?s)^(?=.*SODIPHARM)(?=.*FACTURE N)",
     "linePattern": "^(?<code>\\d{7,13}) (?<label>.+?) {2,}(?<quantity>\\d+) +(?<gross>\\d+)(?: +(?<vat>\\d+,\\d\\d))?(?: +\\d+,\\d+%(?: +\\d+)?)? +(?<price>\\d+)(?: +(?<amount>\\d+))?(?: +(?<public>\\d+))?(?: ENT)?$",
     "referencePattern": "FACTURE N\\S*\\s+(?<ref>R?\\d{6,})",
     "datePattern": "(?m)^du +(?<date>\\d{1,2}/\\d{2}/\\d{2})\\b", "dateFormat": "d/MM/yy"}
  ]
}$SODIPHARM$::jsonb,
       'Formats de l''extranet pro2.sodipharm.sn : BC CSV 2 colonnes (code article Sodipharm = CIP 7 ou EAN 13), '
           || 'facture CSV 9 colonnes (8e colonne non reprise), BL et facture PDF (prix facturé net HT)', 'migration'
FROM global_suppliers s
WHERE s.code = 'SODIPHARM';

INSERT INTO supplier_exchange_profiles (id, supplier_id, version, active, config, notes, published_by)
SELECT gen_random_uuid(), s.id,
       (SELECT coalesce(max(p.version), 0) + 1 FROM supplier_exchange_profiles p WHERE p.supplier_id = s.id), true,
       $UBIPHARM$
{
  "order": {"separator": ";", "encoding": "UTF-8", "header": false, "codeType": "SUPPLIER",
            "codeFallback": ["CIP", "EAN"], "decimalComma": false, "lineEnding": "CRLF",
            "columns": [{"header": "cip", "field": "CODE"}, {"header": "quantite", "field": "QUANTITY"}]},
  "formats": [
    {"name": "BL valorisé CSV / Excel", "kind": "TABLE", "header": true,
     "signature": "(?m)^Etablissement;N\\S* Facture;N\\S* ligne;CIP/EAN13",
     "columns": {"reference": "N° Facture", "code": "#4", "label": "Libellé du produit",
                 "orderedQuantity": "Qté commandée", "freeQuantity": "Qté UG", "quantity": "Qté livrée",
                 "unitPrice": "Prix de cession", "publicPrice": "Prix public", "vatRate": "Tva",
                 "altCodes": "#13,#14,#15,#16,#17"}},
    {"name": "BL valorisé TXT", "kind": "TEXT",
     "signature": "(?m)^\\d+\\t\\d{6,14} - ",
     "linePattern": "^\\d+\\t(?<code>\\d{6,14}) - (?<label>.*?)\\s*\\t(?<price>\\d+(?:\\.\\d+)?)\\t(?<quantity>\\d+)$"},
    {"name": "Commande extranet (export Excel / CSV)", "kind": "TABLE", "header": false,
     "signature": "(?m)^\\d{6,14};\\d+;\\d{6,14};\\d+;\\d+(?:\\.\\d+)?;[^;\\n]+$",
     "columns": {"altCodes": "#1", "orderedQuantity": "#2", "code": "#3", "quantity": "#4", "unitPrice": "#5",
                 "label": "#6"}}
  ]
}$UBIPHARM$::jsonb,
       'Formats de l''extranet client-senegal.ubipharm.com : BC CSV cip;quantite (code Ubipharm = CIP/EAN 13), '
           || 'BL valorisé d''une facture (CSV, Excel, TXT ; codes équivalents repris), export d''une commande '
           || '(CIP commandé / CIP livré) ; la facture PDF n''est pas un PDF texte exploitable', 'migration'
FROM global_suppliers s
WHERE s.code = 'UBIPHARM';

INSERT INTO supplier_exchange_profiles (id, supplier_id, version, active, config, notes, published_by)
SELECT gen_random_uuid(), s.id,
       (SELECT coalesce(max(p.version), 0) + 1 FROM supplier_exchange_profiles p WHERE p.supplier_id = s.id), true,
       $DUOPHARM$
{
  "order": {"separator": ";", "encoding": "UTF-8", "header": false, "codeType": "SUPPLIER",
            "codeFallback": ["EAN", "CIP"], "decimalComma": false, "lineEnding": "CRLF",
            "columns": [{"header": "CIP", "field": "CODE"}, {"header": "Quantité", "field": "QUANTITY"}]},
  "formats": [
    {"name": "BL CSV (export Mes bons de livraison)", "kind": "TABLE", "header": false,
     "signature": "(?m)^\\d{8};\\d+;\\d{6,14};[^;\\n]*;[A-Z]?;\\d+;[\\d.,]+;[\\d.,]+;[\\d.,]+;[\\d.,]+;[\\d.,]+;[\\d.,]+$",
     "columns": {"date": "#1", "reference": "#2", "code": "#3", "label": "#4", "quantity": "#6", "unitPrice": "#7",
                 "publicPrice": "#8"},
     "dateFormat": "ddMMyyyy"},
    {"name": "Bon de livraison PDF", "kind": "PDF",
     "signature": "(?s)^(?=.*(?i:duopharm))(?=.*BON LIVRAISON)",
     "linePattern": "^(?<code>\\d{7,13}) (?<label>.+?)(?: {2,}(?<expiry>\\d{2}/\\d{2,4}(?:/\\d{2,4})?)(?: +(?<lot>\\S+))?)? {2,}(?<ordered>\\d+) +(?<quantity>\\d+)(?: (?<tab>[A-Z]))? +(?<public>\\d+) +(?<price>\\d+)(?: +(?<rem>\\d+(?:[.,]\\d+)?))?(?: +(?<vat>\\d+(?:[.,]\\d+)?))? +(?<amount>\\d{1,3}(?:\\.\\d{3})*)$",
     "continuationPattern": "^ ?[A-Z0-9][A-Z0-9 /,.%+()'*-]{0,40}$",
     "referencePattern": "(?m)^\\d{2}/\\d{2}/\\d{4} +\\d+ +(?<ref>\\d+) */",
     "datePattern": "(?m)^(?<date>\\d{2}/\\d{2}/\\d{4}) +\\d+ +\\d+ */", "dateFormat": "dd/MM/yyyy"}
  ]
}$DUOPHARM$::jsonb,
       'Formats de e-duopharm.sn : BL CSV (sans en-tête) et BL PDF (désignations coupées à 30 caractères recollées) ; '
           || 'BC CIP;quantité à confirmer sur l''extranet', 'migration'
FROM global_suppliers s
WHERE s.code = 'DUOPHARM';
