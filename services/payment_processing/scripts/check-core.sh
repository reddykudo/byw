#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/../src/main/java/in/byw/payment"
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
# Compile the domain and application boundaries without Spring, HTTP or JDBC.
javac --release 21 --limit-modules java.base -classpath "$classes" -d "$classes" \
    application/*.java pricing/FeeCalculator.java provider/{PaymentProvider,SignatureVerifier}.java \
    creation/{PaymentOrderRequest,PaymentReservation,PaymentCreationService}.java \
    lifecycle/{PaymentState,PaymentOrders,PaymentService,RecoveryService,RecoveryStore}.java summary/{FinancialLedger,FinancialSummaryService}.java \
    attempt/{AttemptTransition,EvidenceFailure,FeeAdjustment}.java
