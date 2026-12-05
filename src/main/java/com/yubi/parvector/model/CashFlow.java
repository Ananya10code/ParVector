package com.yubi.parvector.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * ParVector immutable scheduled fixed-income cash flow entry.
 */
public record CashFlow(
        LocalDate accrualStart,
        LocalDate accrualEnd,
        LocalDate paymentDate,
        BigDecimal couponAmount,
        BigDecimal principalAmount,
        BigDecimal yearFractionFromSettlement,
        boolean callableDate,
        BigDecimal callPrice
) {
    public BigDecimal totalAmount() {
        return couponAmount.add(principalAmount);
    }
}
