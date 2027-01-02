package com.skyrocket.core.billing;

import com.skyrocket.core.org.Intermediary;
import java.time.YearMonth;
import java.util.List;

/** Bordereau du mois d'un intermédiaire : ses lignes acquises dans le mois, par date puis numéro de quittance. */
record CommissionStatement(Intermediary organization, YearMonth period, List<CommissionLine> lines) {}
