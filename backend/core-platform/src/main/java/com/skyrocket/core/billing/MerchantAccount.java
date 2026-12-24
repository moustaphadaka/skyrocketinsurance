package com.skyrocket.core.billing;

/**
 * Compte marchand vers lequel les paiements d'un moyen sont dirigés (décision n°8) : celui de l'assureur porteur du
 * risque ({@code INSURER}) ou celui du distributeur qui agrège les encaissements ({@code DISTRIBUTOR}).
 */
public record MerchantAccount(String method, String holderKind, String holderName, String accountCode) {}
