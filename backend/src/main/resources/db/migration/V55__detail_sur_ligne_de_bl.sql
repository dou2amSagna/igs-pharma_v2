-- Vente au détail (CH) réglée depuis une ligne de BL : nombre d'unités dans la boîte et nom de l'unité, reportés sur la
-- fiche article à l'entrée en stock (une ligne en attente de péremption les garde jusque-là).
ALTER TABLE delivery_lines ADD COLUMN units_per_box integer CHECK (units_per_box IS NULL OR units_per_box >= 2);
ALTER TABLE delivery_lines ADD COLUMN retail_unit_label varchar(40);
