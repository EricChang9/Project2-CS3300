package edu.group17.roommates.expense;

public record ExpenseSummaryItem(long amountCents, String currency, ExpenseCategory category,
                                 long personalShareCents) {}
