package com.skyrocket.core.product;

/**
 * Port de vente du module produit (§5.1 étape 5) : offre et tarification d'une version publiée du catalogue du
 * locataire courant. Seule une version {@code PUBLISHED} se vend ; les autres modules (devis) n'en voient rien
 * d'autre.
 */
public interface ProductOffers {

    /**
     * Formules, garanties et variables de la version.
     *
     * @throws com.skyrocket.kernel.error.BusinessException 404 version inconnue, 409 {@code PRODUCT_NOT_SELLABLE}
     *     si elle n'est pas publiée
     */
    Offer offer(String code, String version);

    /**
     * Quittance de la formule demandée, avec le pack juridictionnel en vigueur à la date d'effet.
     *
     * @throws com.skyrocket.kernel.error.BusinessException 400 saisie fausse (pointeurs {@code /plan},
     *     {@code /options/i}, {@code /inputs/x}), 404, 409 {@code PRODUCT_NOT_SELLABLE}, 422 {@code PRICING_FAILED}
     *     si le modèle ne s'exécute pas ou si aucun pack n'est en vigueur à cette date
     */
    SalePrice price(String code, String version, SaleRequest request);

    /**
     * Offre de la version figée d'un contrat déjà vendu (§5.6, avenant) : comme {@link #offer}, mais une version
     * suspendue ou retirée du catalogue s'offre encore.
     *
     * @throws com.skyrocket.kernel.error.BusinessException 404 version inconnue, 409 {@code PRODUCT_NOT_SELLABLE}
     *     si elle n'a jamais été publiée ou est archivée
     */
    Offer reoffer(String code, String version);

    /**
     * Re-tarification d'un contrat déjà vendu (§5.6, avenant) : comme {@link #price}, mais une version suspendue ou
     * retirée du catalogue se tarifie encore, à la date d'effet d'origine du contrat (même pack, même tarif).
     *
     * @throws com.skyrocket.kernel.error.BusinessException mêmes erreurs que {@link #price}
     */
    SalePrice reprice(String code, String version, SaleRequest request);

    /**
     * Version sur laquelle se renouvelle un contrat vendu sur {@code version} (§5.7) : elle-même tant qu'elle est en
     * vente, sinon la version en vente du produit la plus récemment publiée.
     *
     * @throws com.skyrocket.kernel.error.BusinessException 404 si la version est inconnue, 409
     *     {@code PRODUCT_NOT_SELLABLE} si aucune version du produit n'est en vente
     */
    String renewalVersion(String code, String version);

    /**
     * Barème de commission d'une version déjà vendue ou en vente (§5.8) : publiée, suspendue ou retirée.
     *
     * @throws com.skyrocket.kernel.error.BusinessException 404 version inconnue, 409 {@code PRODUCT_NOT_SELLABLE}
     *     si elle n'a jamais été publiée ou est archivée
     */
    CommissionSchedule commissions(String code, String version);

    /**
     * Garanties d'une version déjà vendue ou en vente (§6.2) : nature, plafonds et franchises mis en forme, dans
     * l'ordre de la définition.
     *
     * @throws com.skyrocket.kernel.error.BusinessException 404 version inconnue, 409 {@code PRODUCT_NOT_SELLABLE}
     *     si elle n'a jamais été publiée ou est archivée
     */
    java.util.List<CoverageTerm> coverageTerms(String code, String version);

    /** Nom du produit d'une version, quel que soit son statut ; vide si la version est inconnue. */
    java.util.Optional<LocalizedText> productName(String code, String version);
}
