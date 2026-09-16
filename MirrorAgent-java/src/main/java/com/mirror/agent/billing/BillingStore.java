package com.mirror.agent.billing;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;

@Repository
@RequiredArgsConstructor
public class BillingStore {

    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public WalletSummary wallet(String userId) {
        ensureWallet(userId);
        return jdbcTemplate.queryForObject("""
                        SELECT interview_credits, total_purchased, total_consumed
                        FROM billing_wallets WHERE user_id = ?
                        """,
                (rs, rowNum) -> new WalletSummary(
                        rs.getInt("interview_credits"),
                        rs.getInt("total_purchased"),
                        rs.getInt("total_consumed")
                ),
                userId);
    }

    @Transactional
    public CreditResult consumeCredit(String userId, String referenceId) {
        ensureWallet(userId);
        Integer balance = jdbcTemplate.queryForObject(
                "SELECT interview_credits FROM billing_wallets WHERE user_id = ? FOR UPDATE",
                Integer.class, userId);
        int current = balance == null ? 0 : balance;
        if (current <= 0) {
            return new CreditResult(false, 0);
        }
        int next = current - 1;
        jdbcTemplate.update("""
                UPDATE billing_wallets
                SET interview_credits = ?, total_consumed = total_consumed + 1, updated_at = NOW()
                WHERE user_id = ?
                """, next, userId);
        insertLedger(userId, -1, "interview", referenceId, next);
        return new CreditResult(true, next);
    }

    @Transactional
    public CreditResult refundCredit(String userId, String referenceId) {
        ensureWallet(userId);
        Integer balance = jdbcTemplate.queryForObject(
                "SELECT interview_credits FROM billing_wallets WHERE user_id = ? FOR UPDATE",
                Integer.class, userId);
        int next = (balance == null ? 0 : balance) + 1;
        jdbcTemplate.update("""
                UPDATE billing_wallets
                SET interview_credits = ?, total_consumed = GREATEST(total_consumed - 1, 0), updated_at = NOW()
                WHERE user_id = ?
                """, next, userId);
        insertLedger(userId, 1, "interview_refund", referenceId, next);
        return new CreditResult(true, next);
    }

    public BillingOrder createOrder(BillingOrder order) {
        jdbcTemplate.update("""
                        INSERT INTO billing_orders
                        (order_no, user_id, plan_code, plan_name, amount_fen, credits, status, provider,
                         provider_trade_no, payment_payload, created_at, paid_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                order.orderNo(), order.userId(), order.planCode(), order.planName(),
                order.amountFen(), order.credits(), order.status(), order.provider(),
                order.providerTradeNo(), order.paymentInstructions(),
                Timestamp.valueOf(order.createdAt()),
                order.paidAt() == null ? null : Timestamp.valueOf(order.paidAt()),
                Timestamp.valueOf(order.expiresAt()));
        return order;
    }

    public BillingOrder findOrder(String orderNo) {
        var rows = jdbcTemplate.query("""
                        SELECT order_no, user_id, plan_code, plan_name, amount_fen, credits, status, provider,
                               provider_trade_no, payment_payload, created_at, paid_at, expires_at
                        FROM billing_orders WHERE order_no = ?
                        """,
                (rs, rowNum) -> mapOrder(rs), orderNo);
        return rows.isEmpty() ? null : rows.getFirst();
    }

    @Transactional
    public BillingOrder markPaid(String orderNo, String providerTradeNo) {
        var rows = jdbcTemplate.query("""
                        SELECT order_no, user_id, plan_code, plan_name, amount_fen, credits, status, provider,
                               provider_trade_no, payment_payload, created_at, paid_at, expires_at
                        FROM billing_orders WHERE order_no = ? FOR UPDATE
                        """,
                (rs, rowNum) -> mapOrder(rs), orderNo);
        if (rows.isEmpty()) {
            return null;
        }
        BillingOrder order = rows.getFirst();
        if ("PAID".equals(order.status())) {
            return order;
        }
        if (!"PENDING".equals(order.status()) || order.expiresAt().isBefore(LocalDateTime.now())) {
            return order;
        }

        LocalDateTime paidAt = LocalDateTime.now();
        jdbcTemplate.update("""
                UPDATE billing_orders
                SET status = 'PAID', provider_trade_no = ?, paid_at = ?
                WHERE order_no = ?
                """, providerTradeNo, Timestamp.valueOf(paidAt), orderNo);

        ensureWallet(order.userId());
        Integer balance = jdbcTemplate.queryForObject(
                "SELECT interview_credits FROM billing_wallets WHERE user_id = ? FOR UPDATE",
                Integer.class, order.userId());
        int next = (balance == null ? 0 : balance) + order.credits();
        jdbcTemplate.update("""
                UPDATE billing_wallets
                SET interview_credits = ?, total_purchased = total_purchased + ?, updated_at = NOW()
                WHERE user_id = ?
                """, next, order.credits(), order.userId());
        insertLedger(order.userId(), order.credits(), "purchase", order.orderNo(), next);
        return findOrder(orderNo);
    }

    private void ensureWallet(String userId) {
        jdbcTemplate.update("""
                INSERT IGNORE INTO billing_wallets (user_id, interview_credits, total_purchased, total_consumed)
                VALUES (?, 0, 0, 0)
                """, userId);
    }

    private void insertLedger(String userId, int delta, String reason, String referenceId, int balanceAfter) {
        jdbcTemplate.update("""
                        INSERT INTO billing_credit_ledger
                        (user_id, delta, reason, reference_id, balance_after)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                userId, delta, reason, referenceId, balanceAfter);
    }

    private static BillingOrder mapOrder(java.sql.ResultSet rs) throws java.sql.SQLException {
        Timestamp paidAt = rs.getTimestamp("paid_at");
        return new BillingOrder(
                rs.getString("order_no"),
                rs.getString("user_id"),
                rs.getString("plan_code"),
                rs.getString("plan_name"),
                rs.getInt("amount_fen"),
                rs.getInt("credits"),
                rs.getString("status"),
                rs.getString("provider"),
                rs.getString("provider_trade_no"),
                rs.getString("payment_payload"),
                rs.getTimestamp("created_at").toLocalDateTime(),
                paidAt == null ? null : paidAt.toLocalDateTime(),
                rs.getTimestamp("expires_at").toLocalDateTime()
        );
    }
}