package com.candronex.slices.domain;

/**
 * État d'une slice pour un drone : active seulement si une session PDU a une adresse.
 *
 * @param name    nom métier de la slice
 * @param dnn     réseau de données de la session
 * @param active  vrai quand UERANSIM a monté une interface avec une adresse
 * @param address adresse IPv4 de la session, absente si la slice n'est pas active
 */
public record SliceSession(String name, String dnn, boolean active, String address) {
}
