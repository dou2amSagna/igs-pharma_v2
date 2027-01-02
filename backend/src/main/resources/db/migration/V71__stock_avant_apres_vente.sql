-- Liste des produits vendus, une ligne par vente : stock du logiciel juste avant et juste après la sortie de l'article.
--   stock_before / stock_after : stock total de l'article, en unités au détail (en boîtes sans vente au détail) ; négatif
--                                pour une vente au-delà du stock
--   stock_upb                  : unités par boîte au moment de la vente (la fiche article peut changer ensuite)
-- Vides pour les ventes antérieures, les ventes hors visa et les articles sans suivi de stock.

ALTER TABLE sale_lines
    ADD COLUMN stock_before integer,
    ADD COLUMN stock_after  integer,
    ADD COLUMN stock_upb    integer;
