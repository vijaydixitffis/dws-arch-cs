package com.ffis.arb.review;

/** Review workflow states. */
public final class States {
    private States() {}
    public static final String SUBMITTED = "SUBMITTED";
    public static final String IN_AUTOMATED_REVIEW = "IN_AUTOMATED_REVIEW";
    public static final String INFO_REQUESTED = "INFO_REQUESTED";
    public static final String PENDING_EA_REVIEW = "PENDING_EA_REVIEW";
    public static final String APPROVED = "APPROVED";
    public static final String APPROVED_WITH_CONDITIONS = "APPROVED_WITH_CONDITIONS";
    public static final String REJECTED = "REJECTED";
    public static final String REVIEW_FAILED = "REVIEW_FAILED";

    public static boolean isFinal(String s) {
        return s.equals(APPROVED) || s.equals(APPROVED_WITH_CONDITIONS) || s.equals(REJECTED);
    }
}
