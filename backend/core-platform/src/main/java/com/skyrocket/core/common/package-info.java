/**
 * Socle technique partagé par tous les modules : erreurs RFC 9457, sécurité, contexte de locataire,
 * conventions web. Module ouvert : ses paquets sont utilisables par les modules métier.
 */
@ApplicationModule(displayName = "Socle commun", type = ApplicationModule.Type.OPEN)
package com.skyrocket.core.common;

import org.springframework.modulith.ApplicationModule;
