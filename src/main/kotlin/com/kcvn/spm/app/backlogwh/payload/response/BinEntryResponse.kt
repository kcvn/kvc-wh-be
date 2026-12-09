package com.kcvn.spm.app.backlogwh.payload.response

import java.math.BigDecimal
import java.time.LocalDate

data class BinEntryResponse(
    var locationCode: String? = null,
    var poNumber: String? = null,
    var receivingDate: LocalDate? = null,
    var backlogQty: BigDecimal? = null,
)
