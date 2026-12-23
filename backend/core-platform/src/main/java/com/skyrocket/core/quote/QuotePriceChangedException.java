package com.skyrocket.core.quote;

import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;

/** 409 {@code QUOTE_PRICE_CHANGED} : levée après l'enregistrement du nouveau prix, qui ne doit pas être annulé. */
class QuotePriceChangedException extends BusinessException {

    QuotePriceChangedException(LocalizedMessage detail) {
        super(ErrorCode.QUOTE_PRICE_CHANGED, detail);
    }
}
