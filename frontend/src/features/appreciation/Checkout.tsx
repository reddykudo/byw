/// <reference types="vite/client" />
import { useEffect, useRef, useState } from "react";
import { money, type Preview } from "./publicApi";

type Props = {
  username: string; price?: Preview; invalid: boolean; lock: (locked: boolean) => void;
  details: { name: string; phone: string; message: string };
  consent: { sharingConsent: boolean; whatsappConsent: boolean };
};
type Order = {
  orderId: string; status: string; retryAllowed?: boolean; expiresAt: string;
  paymentStatus: string; paymentDeadlineReached: boolean;
  pricing: { totalPayableInPaise: number };
  receipt?: { referenceId: string; totalPaidInPaise: number; appreciationName: string;
    appreciationAmountInPaise: number; estimatedGatewayFeeInPaise: number; estimatedGatewayTaxInPaise: number; paidAt: string };
  checkout?: { keyId: string; providerOrderId: string; amountInPaise: number; currency: string };
};
type Callback = { razorpay_order_id: string; razorpay_payment_id: string; razorpay_signature: string };
declare global {
  interface Window { Razorpay?: new (options: object) => { open(): void } }
}

async function loadCheckout() {
  if (!window.Razorpay) await new Promise<void>((resolve, reject) => {
    const script = document.createElement("script");
    script.src = "https://checkout.razorpay.com/v1/checkout.js";
    script.onload = () => resolve();
    script.onerror = reject;
    document.head.append(script);
  });
  if (!window.Razorpay) throw new Error();
  return window.Razorpay;
}

async function request(path: string, key?: string, body?: object) {
  const headers = new Headers({ Accept: "application/json" });
  if (key) headers.set("Idempotency-Key", key);
  if (body) headers.set("Content-Type", "application/json");
  const response = await fetch("/api/v1/" + path, {
    method: key || body ? "POST" : "GET", headers, body: JSON.stringify(body),
    credentials: "omit", cache: "no-store", signal: AbortSignal.timeout(35000),
  });
  const result = await response.json();
  if (response.status === 409 && result.metadata?.orderId) return { orderId: result.metadata.orderId };
  if (!response.ok || !result.success) throw new Error(result.code);
  return result.data;
}

export function Checkout({ username, price, invalid, details, consent, lock }: Props) {
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("");
  const key = useRef<string | undefined>(undefined);
  const storage = "pending-order-" + username;
  if (import.meta.env.VITE_SANDBOX_CHECKOUT !== "true") {
    return <p className="public-note">Price preview only. Payments aren’t available yet.</p>;
  }
  async function create() {
    if (busy || invalid || !price) return;
    setBusy(true);
    lock(true);
    try {
      if (!key.current && sessionStorage.getItem(storage)) {
        setNotice("An earlier order request is unresolved. Check its status before starting another payment.");
        return;
      }
      key.current ??= crypto.randomUUID();
      sessionStorage.setItem(storage, key.current);
      const { priceInPaise, estimatedGatewayFeeInPaise, estimatedGatewayTaxInPaise, totalPayableInPaise, currency } = price;
      const created = await request("orders", key.current, {
        username, appreciationItemId: price.appreciationItemId, appreciator: details, consent,
        confirmedPricing: { priceInPaise, estimatedGatewayFeeInPaise, estimatedGatewayTaxInPaise, totalPayableInPaise, currency },
      });
      if (!/^[0-9a-f-]{36}$/i.test(created.orderId)) throw new Error();
      sessionStorage.removeItem(storage);
      location.assign("/orders/" + created.orderId);
    } catch (failure) {
      if (failure instanceof Error && ["PRICE_CHANGED", "CONTRIBUTOR_NOT_AVAILABLE", "INVALID_REQUEST"].includes(failure.message)) {
        sessionStorage.removeItem(storage);
        key.current = undefined;
        lock(false);
        setNotice(failure.message === "PRICE_CHANGED" ? "The price changed. Reload and confirm the new price." : "Order unavailable.");
      } else setNotice("Couldn’t confirm the order. Try again with the same request.");
    } finally { setBusy(false); }
  }
  return <>
    <button className="public-next" disabled={!price || invalid || busy} onClick={create}>Proceed to test checkout</button>
    <p role="status" className="public-note">{notice}</p>
  </>;
}

function available(order: Order) {
  return !order.paymentDeadlineReached && Date.parse(order.expiresAt) > Date.now()
    && order.status === "PAYMENT_PENDING" && order.paymentStatus === "CHECKOUT_READY" && order.checkout;
}

export function OrderPage({ id }: { id: string }) {
  const [order, setOrder] = useState<Order>();
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState("Checking order…");
  const [cycle, setCycle] = useState(0);
  const started = useRef(Date.now());
  const path = "orders/" + id;
  const retryStorage = "retry-" + id;
  const enabled = import.meta.env.VITE_SANDBOX_CHECKOUT === "true";

  async function read(): Promise<Order> {
    const current = await request(path);
    if (current.orderId !== id) throw new Error();
    return current;
  }

  useEffect(() => {
    if (busy) return;
    let stale = false;
    let timer: number;
    async function poll() {
      if (!document.hidden && navigator.onLine) {
        try {
          const current = await read();
          if (stale) return;
          setOrder(current);
          setNotice(current.status === "EXPIRED" ? "Order expired." : current.paymentStatus === "SUCCESSFUL"
            ? "Finalizing your receipt…" : available(current) || current.retryAllowed ? "" : "Checking payment status…");
          if (current.receipt || current.status === "EXPIRED" || available(current) || current.retryAllowed) return;
        } catch { if (!stale) setNotice("Unable to confirm payment. Check again shortly."); }
      }
      const seconds = (Date.now() - started.current) / 1000;
      if (stale || seconds >= 300) return;
      const interval = seconds < 30 ? 5000 : seconds < 120 ? 10000 : 30000;
      timer = window.setTimeout(poll, interval + Math.random() * 500);
    }
    void poll();
    return () => { stale = true; clearTimeout(timer); };
  }, [id, busy, cycle]);

  async function pay() {
    if (!enabled || busy || !order) return;
    setBusy(true);
    setNotice("Checking payment availability…");
    try {
      const Razorpay = await loadCheckout();
      let current = await read();
      if (order.retryAllowed && current.retryAllowed && current.status === "CREATED") {
        const key = sessionStorage.getItem(retryStorage) ?? crypto.randomUUID();
        sessionStorage.setItem(retryStorage, key);
        const result = await request(path + "/retry", key);
        if (result.paymentStatus !== "PROCESSING") sessionStorage.removeItem(retryStorage);
        current = await read();
      }
      const checkout = available(current);
      if (!checkout || checkout.amountInPaise !== current.pricing.totalPayableInPaise
          || current.pricing.totalPayableInPaise !== order.pricing.totalPayableInPaise
          || !/^rzp_test_[A-Za-z0-9]+$/.test(checkout.keyId) || checkout.currency !== "INR") {
        setBusy(false);
        return;
      }
      sessionStorage.removeItem(retryStorage);
      let verifying = false;
      new Razorpay({ key: checkout.keyId, order_id: checkout.providerOrderId, amount: checkout.amountInPaise,
        currency: checkout.currency, retry: { enabled: false },
        modal: { ondismiss: () => { if (!verifying) setBusy(false); } },
        handler: async (callback: Callback) => {
          verifying = true;
          setNotice("Verifying payment…");
          try {
            await request("payments/verify", undefined, { orderId: id, providerOrderId: callback.razorpay_order_id,
              providerPaymentId: callback.razorpay_payment_id, providerSignature: callback.razorpay_signature });
          } catch { setNotice("Verification is pending."); }
          finally { setBusy(false); }
        },
      }).open();
    } catch { setBusy(false); setNotice("Checkout unavailable. Check the order status."); }
  }

  const receipt = order?.status === "SUCCESSFUL" && order.receipt;
  return <div className="public-page">
    <header><span className="public-logo">byw<span>.</span></span></header>
    <main className="public-card public-gift public-order">
      {receipt ? <>
        <h1>Thank you!</h1>
        <dl className="public-price">
          <div><dt>{receipt.appreciationName}</dt><dd>{money(receipt.appreciationAmountInPaise)}</dd></div>
          <div><dt>Estimated gateway fee</dt><dd>{money(receipt.estimatedGatewayFeeInPaise)}</dd></div>
          <div><dt>Estimated tax</dt><dd>{money(receipt.estimatedGatewayTaxInPaise)}</dd></div>
          <div><dt>Paid</dt><dd>{money(receipt.totalPaidInPaise)}</dd></div>
        </dl>
        <p>{new Date(receipt.paidAt).toLocaleString("en-IN")}</p><p>Reference {receipt.referenceId}</p>
      </> : <>
        <h1>Your appreciation</h1>
        {order && <p>Total {money(order.pricing.totalPayableInPaise)}</p>}
        <p role="status">{notice}</p>
        {enabled && order && (available(order) || order.retryAllowed) && <button className="public-next"
          disabled={busy} onClick={pay}>{order.retryAllowed ? "Retry test payment" : "Continue to test payment"}</button>}
        <button disabled={busy} onClick={() => setCycle(value => value + 1)}>Check payment status</button>
        <p className="public-note">Order {id}</p>
      </>}
    </main>
  </div>;
}
