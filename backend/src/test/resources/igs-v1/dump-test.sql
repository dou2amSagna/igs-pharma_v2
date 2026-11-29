-- Extraction IGS v1 fictive pour les tests (format phpMyAdmin)
SET NAMES utf8mb4;

INSERT INTO `rubrique` (`rubriqueID`, `libelleRubrique`, `codeRubrique`) VALUES
(1, 'COMPRIME', 'R1'),
(2, 'SIROPS', 'R2');

INSERT INTO `fournisseur` (`fournisseurID`, `denomination`, `code`, `typeFournisseur`, `telephone`, `adresse`, `contactPers1`, `telephonePers1`) VALUES
(1, 'SODIPHARM', 'SOD', 1, '338590018', 'COLOBANE DAKAR', 'Dr Test', '770000000'),
(11, 'TOUBA TEST BAZAR', 'TB', 2, '', '', '', '');

INSERT INTO `article` (`articleID`, `codePharma`, `codeArticle`, `raccourcis`, `nom`, `tva`, `rubrique`, `tableau`, `forme`, `presentation`, `dosage`, `ls`, `categorie`, `conditionement`, `idCH`, `qteCH`, `vignette`, `dci`, `ct`, `ma`, `indication`, `ci`, `codeSOD`, `codeLBX`, `codeUBI`, `codeDUO`) VALUES
(1, '', '', '', 'MIGTEST PARA 1000MG B/8', 2, 2, 4, 19, '', 2, 2, 1, 2, 0, 0, '', '', '', '', '', '', '1234567', '', '', ''),
(2, '', '', '', 'MIGTEST PARA 1000MG CH', 2, 7, 4, 19, '', 2, 2, 1, 2, 1, 8, '', '', '', '', '', '', '', '', '', ''),
(3, '', '', '', 'MIGTEST crÃ¨me HYDRA 50ML', 1, 1, 4, 34, '', 2, 2, 2, 2, 0, 0, '', '', '', '', '', '', '', '', '', ''),
(4, '', '', '', 'MIGTEST NEGATIF CP B/10', 2, 1, 3, 19, '', 2, 1, 1, 2, 0, 0, '', '', '', '', '', '', '', '', '', ''),
(5, '', '', '', 'MIGTEST PRIX INCOHERENT B/20', 2, 1, 1, 19, '', 2, 2, 1, 2, 0, 0, '', '', '', '', '', '', '', '', '', '');

INSERT INTO `stock` (`idarticle`, `qteTot`, `qteSV`, `qteMAG`, `qteSP`, `qteTotR`, `min`, `max`, `ppuDefaut`, `pcuDefaut`, `qteCom`, `dp`, `da`, `actif`) VALUES
(1, 5, 0, 0, 0, 0, 2, 10, 2000, 1400, 0, '2028-05-01', '0000-00-00', 'OUI'),
(2, 3, 0, 0, 0, 0, 0, 0, 300, 175, 0, '0000-00-00', '0000-00-00', 'OUI'),
(3, 0, 0, 0, 0, 0, 0, 0, 4500, 3000, 0, '0000-00-00', '0000-00-00', 'OUI'),
(4, -2, 0, 0, 0, 0, 0, 5, 1000, 700, 0, '0000-00-00', '0000-00-00', 'OUI'),
(5, 1, 0, 0, 0, 0, 10, 2, 3000, 5000, 0, '0000-00-00', '0000-00-00', 'OUI');

INSERT INTO `codebarre` (`id`, `idarticle`, `idfournisseur`, `codebarre`) VALUES
(1, 1, 1, '3400930000123'),
(2, 3, 11, '3400930000124'),
(3, 999, 1, '3400930000999');

INSERT INTO `lignebl` (`id`, `blN`, `article`, `tva`, `datePeremption`, `quantite`, `qteRB`, `unite`, `pcu`, `ppu`, `lot`, `livre`, `dateEnreg`, `timeEnreg`, `lieu`) VALUES
(1, 'BL1', '5', 0, '2027-03-01', 1, 1, 0, 5000, 3000, '', 'OUI', '2026-08-18', '10:00:00', 0);

INSERT INTO `client` (`clientID`, `nomClient`, `prenomClient`, `cin`, `adresse`, `telephone`, `pays`, `code`, `email`) VALUES
(1, 'DEPOT MIGTEST', '', '', 'BAKEL', '770000001', 0, 0, ''),
(2, 'KANE', 'AWA', '', '', '770000002', 0, 0, 'pas-un-email');

INSERT INTO `vente` (`venteID`, `caisseiid`, `dateVente`, `reduction`, `mrecu`, `modalite`, `ipm`, `client`, `compagnie`, `auteur`, `espece`, `wave`, `om`, `nature`, `regle`, `frais`) VALUES
(10, 1, '2026-08-20 10:00:00', 0, 0, 'BON', '', '', '', 'test', 0, 0, 0, 'PRET', '', 0),
(11, 1, '2026-09-02 11:00:00', 100, 2000, 'ESPECE', '', '', '', 'test', 0, 0, 0, 'COMPTANT', '', 0),
(12, 1, '2026-09-02 12:00:00', 0, 0, 'ESPECE', '', '', '', 'test', 0, 0, 0, 'COMPTANT', '', 0),
(13, 1, '2026-09-03 12:00:00', 0, 0, 'BON', '', '', '', 'test', 0, 0, 0, 'PRET', '', 0);

INSERT INTO `lignevente` (`id`, `idcaisse`, `idvente`, `idarticle`, `quantiteV`, `qteRV`, `dateP`, `fournisseur`, `ppuV`, `pcuV`, `dateligne`, `timeligne`, `avoir`, `auteur`) VALUES
(1, 1, 10, 1, 2, 0, '0000-00-00', 0, 2000, 1400, '0000-00-00', '00:00:00', 'NON', ''),
(2, 1, 11, 3, 1, 0, '0000-00-00', 0, 1600, 1000, '0000-00-00', '00:00:00', 'NON', ''),
(3, 1, 13, 4, 1, 0, '0000-00-00', 0, 1000, 700, '0000-00-00', '00:00:00', 'NON', '');

INSERT INTO `pret` (`pretID`, `datePret`, `idvente`, `idClient`, `etat`) VALUES
(1, '2026-08-20 10:00:00', 10, 1, ''),
(2, '2026-09-03 12:00:00', 13, 2, 'PAYE'),
(3, '2026-09-04 12:00:00', 404, 1, '');

INSERT INTO `versement` (`versementID`, `idclient`, `dateVers`, `modalite`, `montant`, `idcaisse`, `auteur`) VALUES
(1, 1, '2026-08-25', 'ESPECE', 2500, 0, 'test'),
(2, 2, '2026-09-05', 'ESPECE', 1500, 0, 'test');

INSERT INTO `compagnie` (`compagnieID`, `nomCompagnie`, `typecompagnie`, `adresse`, `telephone`, `code`) VALUES
(1, 'MUSUSEP MIGTEST', 'ASSURANCE', 'DIAMNIADIO', '775057289', 'Mutuelle Sante Secteur Primaire');

INSERT INTO `adherant` (`adherantID`, `nomClient`, `prenomClient`, `cin`, `adresse`, `telephone`, `pays`, `code`, `email`, `compagnie`, `codeA`, `codeF`, `pourcentage`) VALUES
(1, 'ABDOU', 'DIOP', '', '', '', 0, 0, '', 1, 'A-77', 'F-1', 80),
(2, 'SANS', 'COMPAGNIE', '', '', '', 0, 0, '', 9, 'A-78', '', 50);

INSERT INTO `fonction` (`fonctionID`, `libelleFonct`, `codeFonct`) VALUES
(1, 'Pharmacien Titulaire', 'PT'),
(5, 'Caissier', 'Caissier');

INSERT INTO `ressourcehumaine` (`ressourceHumaineID`, `prenom`, `nom`, `fonction`) VALUES
(1, 'Fadel', 'TEST', 1),
(2, 'Awa', 'CAISSE', 5);

INSERT INTO `users` (`userID`, `idRH`, `login`, `password`, `profile`) VALUES
(1, 1, 'admin', 'e10adc3949ba59abbe56e057f20f883e', 'PT'),
(2, 2, '2CAISSECAI@pm', 'e10adc3949ba59abbe56e057f20f883e', 'Caissier');

INSERT INTO `site` (`siteID`, `denomination`, `pt`, `numArret`, `numPharmacie`, `ninea`, `adresse`, `email`, `region`) VALUES
(1, 'PHARMACIE MIGTEST', 'FADEL TEST', '000001', '00001/MSAS/DPM', '000000001', 'BAKEL', 'pharmacie@example.com', 'BAKEL');
INSERT INTO `parametrage` (`id`, `pourcentageBM`, `recette`, `articleTotal`, `arisque`, `arisquedp`, `criterepp`, `nbrJourCom`) VALUES
(1, 70, 'NON', 'OUI', 11, 6, 'DP', 8);
COMMIT;
