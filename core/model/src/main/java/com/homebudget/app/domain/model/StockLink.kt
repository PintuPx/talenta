package com.homebudget.app.domain.model

/** What a line carries. picked && itemUid == null means the user chose "Not a stock item". */
data class StockLink(val itemUid: String?, val picked: Boolean)
