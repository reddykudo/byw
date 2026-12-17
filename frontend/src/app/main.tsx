import { useCallback, useEffect, useState } from "react";
import type { FormEvent, ReactNode } from "react";
import { createRoot } from "react-dom/client";
import "./contributor.css";
import "./contributor-adjustments.css";
import { OrderPage } from "../features/appreciation/Checkout";
import { PublicProfile } from "../features/appreciation/PublicProfile";

type Envelope<T> = { success: boolean; code: string; message: string; data: T; errors: { field?: string; message: string }[] };
type Session = { authenticated: boolean };
type Totals = { currency: string; transactionCount: number; grossAppreciationInPaise: number; platformCommissionInPaise: number; netEarningsInPaise: number };
type Dashboard = { lifetime: Totals; currentMonth: Totals };
type Transaction = { orderId: string; appreciation: { name: string; amountInPaise: number }; financials: { grossAppreciationInPaise: number; platformCommissionInPaise: number; netEarningsInPaise: number; currency: string }; appreciator: { name: string | null; phone: string | null; message: string | null; anonymous: boolean }; paymentStatus: string; createdAt: string; completedAt: string };
type TransactionPage = { transactions: Transaction[]; pagination: { limit: number; hasMore: boolean; nextCursor: string | null } };
type Profile = { contributorId: string; fullName: string; username: string; email: string; primaryPhone: string; secondaryPhone: string | null; status: string; category: { code: string; name: string }; biography: string | null; profilePictureUrl: string; socialLinks: { platform: string; url: string; displayName: string | null }[] };
type Csrf = { token: string; headerName: string };

class ApiFailure extends Error { constructor(message: string, readonly status: number) { super(message); } }

async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  let response: Response;
  try { response = await fetch(path, { ...init, credentials: "same-origin", headers: { Accept: "application/json", ...init.headers } }); }
  catch { throw new ApiFailure("Could not reach the service. Check your connection and try again.", 0); }
  const body = await response.json().catch(() => null) as Envelope<T> | null;
  if (!body || response.status >= 500) throw new ApiFailure("The service is temporarily unavailable. Please try again.", response.status);
  if (!response.ok || !body.success) throw new ApiFailure(body?.message || "The request failed. Please try again.", response.status);
  return body.data;
}

async function getCsrf(): Promise<Csrf> { return api<Csrf>("/api/v1/contributors/csrf"); }
function csrfHeaderFor(token: Csrf) { return { [token.headerName]: token.token }; }
const money = (paise: number) => new Intl.NumberFormat("en-IN", { style: "currency", currency: "INR" }).format(paise / 100);
const date = (value: string) => new Intl.DateTimeFormat("en-IN", { dateStyle: "medium", timeStyle: "short" }).format(new Date(value));

function App() {
  const [route, setRoute] = useState(location.pathname);
  useEffect(() => {
    const onPop = () => setRoute(location.pathname);
    addEventListener("popstate", onPop);
    return () => removeEventListener("popstate", onPop);
  }, []);
  if (/^\/orders\/[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/i.test(route)) {
    return <OrderPage key={route} id={route.slice(8)}/>;
  }
  if (route.startsWith("/c/")) {
    const username = route.slice(3);
    return <PublicProfile key={username} username={username}/>;
  }
  return <ContributorApp route={route} setRoute={setRoute}/>;
}

function ContributorApp({ route, setRoute }: { route: string; setRoute: (path: string) => void }) {
  const [authenticated, setAuthenticated] = useState<boolean | null>(null);
  const [sessionUnavailable, setSessionUnavailable] = useState(false);
  const [csrf, setCsrf] = useState<Csrf | null>(null);
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);

  const navigate = useCallback((path: string) => { history.pushState({}, "", path); setRoute(path); setError(""); setNotice(""); }, [setRoute]);
  useEffect(() => { setError(""); }, [route]);
  const [sessionAttempt, setSessionAttempt] = useState(0);
  function checkSession() {
    setSessionUnavailable(false);
    setError("");
    setSessionAttempt(attempt => attempt + 1);
  }
  useEffect(() => {
    let current = true;
    api<Session>("/api/v1/contributors/session", { signal: AbortSignal.timeout(12000) })
      .then(session => {
        if (!current) return;
        if (typeof session?.authenticated !== "boolean") throw new Error("Invalid session response");
        setAuthenticated(session.authenticated);
      })
      .catch(() => { if (current) setSessionUnavailable(true); });
    return () => { current = false; };
  }, [sessionAttempt]);

  const handleFeatureError = useCallback((failure: unknown) => {
    if (failure instanceof ApiFailure && failure.status === 403 && route !== "/contributor/password") {
      navigate("/contributor/password");
      setNotice("Your password must be changed before you can continue.");
      return;
    }
    setError(failure instanceof Error ? failure.message : "The request failed. Please try again.");
  }, [navigate, route]);
  async function login(email: string, password: string) {
    setBusy(true); setError("");
    try {
      const currentCsrf = csrf ?? await getCsrf(); setCsrf(currentCsrf);
      await api<Session>("/api/v1/contributors/login", { method: "POST", headers: { "Content-Type": "application/json", [currentCsrf.headerName]: currentCsrf.token }, body: JSON.stringify({ email, password }) });
      setSessionUnavailable(false);
      setCsrf(null);
      setAuthenticated(true);
      navigate("/contributor/dashboard");
      setCsrf(await getCsrf());
    } catch (failure) { setCsrf(null); setError(failure instanceof Error ? failure.message : "Sign in failed."); }
    finally { setBusy(false); }
  }
  async function logout() {
    setBusy(true); setError("");
    try {
      const currentCsrf = csrf ?? await getCsrf();
      await api<void>("/api/v1/contributors/logout", { method: "POST", headers: csrfHeaderFor(currentCsrf) });
      setAuthenticated(false); setCsrf(await getCsrf()); navigate("/contributor/login");
    } catch (failure) { setError(failure instanceof Error ? failure.message : "Could not sign out."); }
    finally { setBusy(false); }
  }
  const isLogin = route === "/contributor/login" || route === "/";
  useEffect(() => {
    if (authenticated === false && !isLogin) navigate("/contributor/login");
    if (authenticated === true && isLogin) navigate("/contributor/dashboard");
  }, [authenticated, isLogin, navigate]);
  if (!isLogin && authenticated === null && sessionUnavailable) return <main className="loading-screen"><h2>Can’t check your session</h2><p>The service may be temporarily unavailable. Your sign-in state is unchanged.</p><button className="button button-secondary" onClick={checkSession}>Try again</button></main>;
  if (!isLogin && authenticated === null) return <main className="loading-screen"><span className="spinner"/><p>Checking your session…</p></main>;
  if ((authenticated === false && !isLogin) || (authenticated === true && isLogin)) return <main className="loading-screen"><span className="spinner"/><p>Opening your contributor space…</p></main>;

  const title = route.includes("transactions/") ? "Transaction details" : route.includes("transactions") ? "Transactions" : route.includes("profile") ? "Your profile" : route.includes("password") ? "Password" : "Dashboard";
  return <div className="app-shell">
    {authenticated && <aside className="sidebar">
      <a className="brand" href="/contributor/dashboard" onClick={(event) => { event.preventDefault(); navigate("/contributor/dashboard"); }}><span className="brand-mark">b</span><span>byw<span className="brand-dot">.</span><small>CREATOR SPACE</small></span></a>
      <div className="side-label">YOUR SPACE</div>
      <NavItem path="/contributor/dashboard" active={route === "/contributor/dashboard"} onNavigate={navigate} icon="▦">Overview</NavItem>
      <NavItem path="/contributor/transactions" active={route.includes("transactions")} onNavigate={navigate} icon="↗">Transactions</NavItem>
      <NavItem path="/contributor/profile" active={route === "/contributor/profile"} onNavigate={navigate} icon="◉">Profile</NavItem>
      <NavItem path="/contributor/password" active={route === "/contributor/password"} onNavigate={navigate} icon="⌑">Password</NavItem>
      <div className="sidebar-bottom"><div className="secure-note"><span>◈</span><p>Your account is private.<br/>Your earnings are yours.</p></div><button className="logout-button" onClick={logout} disabled={busy}>↗ <span>Sign out</span></button></div>
    </aside>}
    <main className="main-area">
      {authenticated && <header className="topbar"><div className="mobile-brand">byw<span>.</span></div><div className="topbar-title">Contributor portal <span>/</span> {title}</div><div className="account-chip"><span className="account-avatar">C</span><span>Contributor</span></div></header>}
      <div className={authenticated ? "page-content" : "login-wrap"}>
        {authenticated && error && <div className="alert alert-error" role="alert"><span>!</span>{error}<button aria-label="Dismiss message" onClick={() => setError("")}>×</button></div>}
        {notice && <div className="alert alert-success" role="status">✓ {notice}<button aria-label="Dismiss message" onClick={() => setNotice("")}>×</button></div>}
        {!authenticated ? <LoginPage onLogin={login} busy={busy} checking={authenticated === null && !sessionUnavailable}>
          {error ? <div className="alert alert-error" role="alert">{error}</div>
            : sessionUnavailable && <div className="alert alert-error" role="status">
              Sign-in service unavailable. <button type="button" onClick={checkSession} disabled={busy}>Retry</button>
            </div>}
        </LoginPage> : route === "/contributor/dashboard" ? <DashboardPage onNavigate={navigate} onError={handleFeatureError}/> : route === "/contributor/transactions" ? <TransactionsPage onNavigate={navigate} onError={handleFeatureError}/> : route.startsWith("/contributor/transactions/") ? <TransactionDetailPage orderId={route.split("/").at(-1) ?? ""} onNavigate={navigate} onError={handleFeatureError}/> : route === "/contributor/profile" ? <ProfilePage csrf={csrf} onCsrf={setCsrf} onError={handleFeatureError} onNotice={setNotice}/> : route === "/contributor/password" ? <PasswordPage csrf={csrf} onError={setError} onNotice={setNotice} onSignedOut={() => { setAuthenticated(false); navigate("/contributor/login"); setNotice("Password changed. Sign in with your new password."); }}/> : <NotFound onNavigate={navigate}/>}
      </div>
    </main>
  </div>;
}

function NavItem({ path, active, onNavigate, icon, children }: { path: string; active: boolean; onNavigate: (path: string) => void; icon: string; children: string }) {
  return <a className={`nav-item ${active ? "active" : ""}`} href={path} onClick={(event) => { event.preventDefault(); onNavigate(path); }}><span className="nav-icon">{icon}</span>{children}{active && <span className="nav-indicator"/>}</a>;
}

function LoginPage({ onLogin, busy, checking, children }: { checking: boolean; children: ReactNode; onLogin: (email: string, password: string) => void; busy: boolean }) {
  const [email, setEmail] = useState(""); const [password, setPassword] = useState("");
  return <section className="login-card"><div className="login-brand">byw<span>.</span></div><div className="eyebrow">CONTRIBUTOR PORTAL</div><h1>Welcome back.</h1><p className="muted">Sign in to manage your profile and view your appreciation.</p>
    {children}
    <form onSubmit={(event) => { event.preventDefault(); if (!busy && !checking) onLogin(email, password); }}>
      <label>Email address<input type="email" autoComplete="username" required maxLength={254} value={email} onChange={(event) => setEmail(event.target.value)} placeholder="you@example.com"/></label>
      <label>Password<input type="password" autoComplete="current-password" required value={password} onChange={(event) => setPassword(event.target.value)} placeholder="Enter your password"/></label>
      <button className="button button-primary button-wide" disabled={busy || checking}>{checking ? "Checking session…" : busy ? "Signing in…" : "Sign in"}<span>→</span></button>
    </form><p className="login-foot">Access is provided by your platform operator.</p>
  </section>;
}

function DashboardPage({ onNavigate, onError }: { onNavigate: (path: string) => void; onError: (message: string) => void }) {
  const [dashboard, setDashboard] = useState<Dashboard | null>(null); const [busy, setBusy] = useState(true);
  const load = useCallback(() => { setBusy(true); api<Dashboard>("/api/v1/contributors/me/dashboard").then(setDashboard).catch((failure: unknown) => onError(failure instanceof Error ? failure.message : "Could not load dashboard.")).finally(() => setBusy(false)); }, [onError]);
  useEffect(() => { load(); }, [load]);
  if (busy && !dashboard) return <Loading title="Loading your overview…"/>;
  if (!dashboard) return <RetryPanel onRetry={load}/>;
  const metrics = [{ label: "Total appreciated", value: money(dashboard.lifetime.grossAppreciationInPaise), detail: `${dashboard.lifetime.transactionCount} successful contributions`, icon: "↗" }, { label: "Platform commission", value: money(dashboard.lifetime.platformCommissionInPaise), detail: "Across completed contributions", icon: "◇" }, { label: "Your net earnings", value: money(dashboard.lifetime.netEarningsInPaise), detail: "Before any settlement", icon: "✳" }];
  return <><PageHeading eyebrow="YOUR IMPACT" title="Overview" subtitle="A clear view of the appreciation you’ve received." action={<button className="button button-secondary" onClick={() => onNavigate("/contributor/transactions")}>View transactions <span>→</span></button>}/>
    {busy && <div className="inline-loading">Refreshing…</div>}
    <div className="metric-grid">{metrics.map((metric) => <article className="metric-card" key={metric.label}><div className="metric-top"><span>{metric.label}</span><span className="metric-icon">{metric.icon}</span></div><strong>{metric.value}</strong><small>{metric.detail}</small></article>)}</div>
    <section className="month-card"><div><div className="eyebrow">THIS MONTH</div><h2>Current month at a glance</h2><p className="muted">Based on completed contributions in India Standard Time.</p></div><div className="month-stats"><div><small>Contributions</small><strong>{dashboard.currentMonth.transactionCount}</strong></div><div><small>Appreciation</small><strong>{money(dashboard.currentMonth.grossAppreciationInPaise)}</strong></div><div><small>Net earnings</small><strong>{money(dashboard.currentMonth.netEarningsInPaise)}</strong></div></div></section>
    <div className="info-note"><span>ⓘ</span><p>Net earnings show your share after platform commission. They don’t indicate payout or settlement status.</p></div>
  </>;
}

function TransactionsPage({ onNavigate, onError }: { onNavigate: (path: string) => void; onError: (message: string) => void }) {
  const [page, setPage] = useState<TransactionPage | null>(null); const [cursor, setCursor] = useState<string | null>(null); const [busy, setBusy] = useState(true); const [loadingMore, setLoadingMore] = useState(false); const [loadFailed, setLoadFailed] = useState(false);
  const load = useCallback((nextCursor?: string | null, append = false) => {
    setLoadFailed(false);
    append ? setLoadingMore(true) : setBusy(true);
    const query = new URLSearchParams({ limit: "20" }); if (nextCursor) query.set("cursor", nextCursor);
    api<TransactionPage>(`/api/v1/contributors/me/transactions?${query}`).then((result) => { setPage((existing) => append && existing ? { ...result, transactions: [...existing.transactions, ...result.transactions] } : result); setCursor(result.pagination.nextCursor); }).catch((failure: unknown) => { setLoadFailed(true); onError(failure instanceof Error ? failure.message : "Could not load transactions."); }).finally(() => { setBusy(false); setLoadingMore(false); });
  }, [onError]);
  useEffect(() => { load(); }, [load]);
  return <><PageHeading eyebrow="YOUR HISTORY" title="Transactions" subtitle="Review successful appreciation and the amounts recorded for each one." action={<button className="button button-secondary" onClick={() => load()}>↻ Refresh</button>}/>
    <section className="panel transaction-panel"><div className="panel-heading"><div><h2>Successful contributions</h2><p>Most recent first · Values shown in INR</p></div>{page && <span className="count-pill">{page.transactions.length} shown</span>}</div>
      {busy && !page ? <Loading title="Loading transactions…"/> : page?.transactions.length ? <><div className="table-scroll"><table><thead><tr><th>APPRECIATOR</th><th>APPRECIATION</th><th>YOUR NET</th><th>COMPLETED</th><th></th></tr></thead><tbody>{page.transactions.map((transaction) => <tr key={transaction.orderId} onClick={() => onNavigate(`/contributor/transactions/${transaction.orderId}`)} tabIndex={0} onKeyDown={(event) => { if (event.key === "Enter") onNavigate(`/contributor/transactions/${transaction.orderId}`); }}><td><strong>{transaction.appreciator.anonymous ? "Anonymous" : transaction.appreciator.name || "Appreciator"}</strong><small>{transaction.appreciation.name}</small></td><td>{money(transaction.financials.grossAppreciationInPaise)}</td><td className="net-value">{money(transaction.financials.netEarningsInPaise)}</td><td>{date(transaction.completedAt)}</td><td className="row-arrow">→</td></tr>)}</tbody></table></div>{page.pagination.hasMore && <div className="load-more"><button className="button button-secondary" disabled={loadingMore || !cursor} onClick={() => load(cursor, true)}>{loadingMore ? "Loading…" : "Load more"}</button></div>}</> : page && !page.transactions.length ? <div className="empty-state"><span>◌</span><h3>No transactions yet</h3><p>Successful contributions will appear here.</p></div> : loadFailed ? <div className="empty-state"><button className="button button-secondary" onClick={() => load()}>Try again</button></div> : null}
    </section>
  </>;
}

function TransactionDetailPage({ orderId, onNavigate, onError }: { orderId: string; onNavigate: (path: string) => void; onError: (message: string) => void }) {
  const [transaction, setTransaction] = useState<Transaction | null>(null); const [busy, setBusy] = useState(true);
  useEffect(() => { let active = true; api<Transaction>(`/api/v1/contributors/me/transactions/${encodeURIComponent(orderId)}`).then((result) => { if (active) setTransaction(result); }).catch((failure: unknown) => { if (active) onError(failure instanceof Error ? failure.message : "Could not load transaction."); }).finally(() => { if (active) setBusy(false); }); return () => { active = false; }; }, [orderId, onError]);
  if (busy) return <Loading title="Loading transaction…"/>;
  if (!transaction) return <><PageHeading eyebrow="TRANSACTION" title="Details"/><div className="empty-state"><h3>Transaction unavailable</h3><p>This transaction could not be found.</p><button className="button button-secondary" onClick={() => onNavigate("/contributor/transactions")}>Back to transactions</button></div></>;
  return <><button className="back-link" onClick={() => onNavigate("/contributor/transactions")}>← Back to transactions</button><PageHeading eyebrow="TRANSACTION DETAIL" title={transaction.appreciation.name} subtitle={`Completed ${date(transaction.completedAt)}`} action={<span className="status-pill">✓ Successful</span>}/>
    <section className="panel detail-panel"><div className="detail-person"><span className="large-avatar">{transaction.appreciator.anonymous ? "A" : (transaction.appreciator.name || "A").charAt(0).toUpperCase()}</span><div><small>APPRECIATOR</small><h2>{transaction.appreciator.anonymous ? "Anonymous" : transaction.appreciator.name || "Appreciator"}</h2><p>Received {date(transaction.createdAt)}</p></div></div><div className="detail-lines"><MoneyLine label="Appreciation" value={transaction.financials.grossAppreciationInPaise}/><MoneyLine label="Platform commission" value={transaction.financials.platformCommissionInPaise}/><MoneyLine label="Your net earnings" value={transaction.financials.netEarningsInPaise} strong/></div><div className="info-note"><span>ⓘ</span><p>Net earnings are not a confirmation of payout or settlement.</p></div></section>
    {!transaction.appreciator.anonymous && (transaction.appreciator.phone || transaction.appreciator.message) && <section className="panel appreciator-note"><div className="eyebrow">SHARED WITH YOU</div>{transaction.appreciator.phone && <p><small>Phone</small>{transaction.appreciator.phone}</p>}{transaction.appreciator.message && <p><small>Message</small>{transaction.appreciator.message}</p>}</section>}
  </>;
}
function MoneyLine({ label, value, strong = false }: { label: string; value: number; strong?: boolean }) { return <div className={strong ? "money-line money-total" : "money-line"}><span>{label}</span><strong>{money(value)}</strong></div>; }

function ProfilePage({ csrf, onCsrf, onError, onNotice }: { csrf: Csrf | null; onCsrf: (token: Csrf) => void; onError: (message: string) => void; onNotice: (message: string) => void }) {
  const [profile, setProfile] = useState<Profile | null>(null); const [biography, setBiography] = useState(""); const [secondaryPhone, setSecondaryPhone] = useState(""); const [links, setLinks] = useState<Profile["socialLinks"]>([]); const [picture, setPicture] = useState<File | null>(null); const [preview, setPreview] = useState(""); const [busy, setBusy] = useState(false); const [loadFailed, setLoadFailed] = useState(false);
  const [original, setOriginal] = useState<{ biography: string; secondaryPhone: string; socialLinks: Profile["socialLinks"] } | null>(null);
  const profileChanged = original !== null && (biography !== original.biography || secondaryPhone !== original.secondaryPhone || JSON.stringify(links) !== JSON.stringify(original.socialLinks));
  useEffect(() => { let active = true; api<Profile>("/api/v1/contributors/me").then((result) => { if (!active) return; setProfile(result); setBiography(result.biography || ""); setSecondaryPhone(result.secondaryPhone || ""); setLinks(result.socialLinks || []); setOriginal({ biography: result.biography || "", secondaryPhone: result.secondaryPhone || "", socialLinks: result.socialLinks || [] }); }).catch((failure: unknown) => { setLoadFailed(true); onError(failure instanceof Error ? failure.message : "Could not load profile."); }); return () => { active = false; }; }, [onError]);
  useEffect(() => () => { if (preview) URL.revokeObjectURL(preview); }, [preview]);
  function choosePicture(file?: File) { if (preview) URL.revokeObjectURL(preview); setPicture(file || null); setPreview(file ? URL.createObjectURL(file) : ""); }
  async function save(event: FormEvent) {
    event.preventDefault(); setBusy(true); onError("");
    try {
      const csrfToken = csrf ?? await getCsrf(); onCsrf(csrfToken);
      const form = new FormData();
      const update: Record<string, unknown> = {};
      if (original && biography !== original.biography) update.biography = biography || null;
      if (original && secondaryPhone !== original.secondaryPhone) update.secondaryPhone = secondaryPhone || null;
      if (original && JSON.stringify(links) !== JSON.stringify(original.socialLinks)) update.socialLinks = links;
      if (Object.keys(update).length > 0) form.append("profile", new Blob([JSON.stringify(update)], { type: "application/json" }));
      if (picture) form.append("picture", picture);
      const updated = await api<Profile>("/api/v1/contributors/me/profile", { method: "PATCH", headers: csrfHeaderFor(csrfToken), body: form });
      setProfile(updated); setBiography(updated.biography || ""); setSecondaryPhone(updated.secondaryPhone || ""); setLinks(updated.socialLinks || []);
      setOriginal({ biography: updated.biography || "", secondaryPhone: updated.secondaryPhone || "", socialLinks: updated.socialLinks || [] });
      setPicture(null); choosePicture(); onNotice("Your profile has been updated.");
    } catch (failure) { onError(failure instanceof Error ? failure.message : "Could not save profile."); }
    finally { setBusy(false); }
  }
  if (!profile) return loadFailed ? <div className="empty-state"><h3>We couldn’t load your profile</h3><p>Your changes haven’t been submitted.</p><button className="button button-secondary" onClick={() => location.reload()}>Try again</button></div> : <Loading title="Loading your profile…"/>;
  return <><PageHeading eyebrow="YOUR DETAILS" title="Profile" subtitle="Keep your public profile up to date."/><form onSubmit={save} className="profile-layout"><section className="panel profile-main"><div className="panel-heading"><div><h2>Profile information</h2><p>Your name and account details are managed by the platform operator.</p></div></div>
      <div className="identity-grid"><label>Full name<input value={profile.fullName} readOnly/></label><label>Email address<input value={profile.email} readOnly/></label><label>Primary phone<input value={profile.primaryPhone} readOnly/></label><label>Category<input value={profile.category.name} readOnly/></label></div>
      <label>Biography <span className="field-hint">{[...biography].length}/100</span><textarea value={biography} rows={4} onChange={(event) => { if ([...event.target.value].length <= 100) setBiography(event.target.value); }} placeholder="Tell people a little about your work"/></label>
      <label>Secondary phone <span className="field-hint">Optional · +91 format</span><input type="tel" inputMode="tel" value={secondaryPhone} onChange={(event) => setSecondaryPhone(event.target.value)} placeholder="+919876543210" pattern="\+91[6-9][0-9]{9}"/></label>
      <div className="form-section-heading"><div><h3>Social links</h3><p>Share up to 10 approved HTTPS profiles.</p></div><button type="button" className="text-button" disabled={links.length >= 10} onClick={() => setLinks((items) => [...items, { platform: "WEBSITE", url: "", displayName: null }])}>＋ Add link</button></div>
      {links.map((link, index) => <div className="social-row" key={`${index}-${link.platform}`}><select aria-label="Social platform" value={link.platform} onChange={(event) => setLinks((items) => items.map((item, itemIndex) => itemIndex === index ? { ...item, platform: event.target.value } : item))}>{["WEBSITE", "YOUTUBE", "INSTAGRAM", "FACEBOOK", "LINKEDIN", "X", "GITHUB"].map((platform) => <option key={platform}>{platform}</option>)}</select><input aria-label="HTTPS social link" type="url" required value={link.url} onChange={(event) => setLinks((items) => items.map((item, itemIndex) => itemIndex === index ? { ...item, url: event.target.value } : item))} placeholder="https://"/><input aria-label="Link display name (optional)" value={link.displayName || ""} maxLength={50} onChange={(event) => setLinks((items) => items.map((item, itemIndex) => itemIndex === index ? { ...item, displayName: event.target.value || null } : item))} placeholder="Display name (optional)"/><button type="button" aria-label="Remove social link" className="remove-link" onClick={() => setLinks((items) => items.filter((_, itemIndex) => itemIndex !== index))}>×</button></div>)}
      <div className="form-actions"><button className="button button-primary" disabled={busy || (!profileChanged && !picture)}>{busy ? "Saving…" : "Save changes"}</button></div>
    </section><aside className="panel picture-panel"><div className="eyebrow">PROFILE PICTURE</div><div className="picture-preview">{preview || profile.profilePictureUrl ? <img src={preview || profile.profilePictureUrl} alt="Profile preview"/> : <span>{profile.fullName.charAt(0)}</span>}</div><p>Upload a JPG, PNG, or WebP image up to 5 MB. It will be resized before storage.</p><label className="button button-secondary upload-button">Choose image<input type="file" accept="image/jpeg,image/png,image/webp" onChange={(event) => choosePicture(event.target.files?.[0])}/></label>{picture && <button type="button" className="text-button clear-picture" onClick={() => choosePicture()}>Remove selected image</button>}</aside></form></>;
}

function PasswordPage({ csrf, onError, onNotice, onSignedOut }: { csrf: Csrf | null; onError: (message: string) => void; onNotice: (message: string) => void; onSignedOut: () => void }) {
  const [currentPassword, setCurrent] = useState(""); const [newPassword, setNew] = useState(""); const [confirmation, setConfirmation] = useState(""); const [busy, setBusy] = useState(false);
  async function submit(event: FormEvent) {
    event.preventDefault(); onError(""); if (newPassword !== confirmation) { onError("The new passwords do not match."); return; }
    setBusy(true);
    try { const token = csrf ?? await getCsrf(); await api<void>("/api/v1/contributors/me/password", { method: "PUT", headers: { "Content-Type": "application/json", ...csrfHeaderFor(token) }, body: JSON.stringify({ currentPassword, newPassword }) }); onNotice("Password changed. Sign in with your new password."); onSignedOut(); }
    catch (failure) { onError(failure instanceof Error ? failure.message : "Could not change password."); }
    finally { setBusy(false); }
  }
  return <><PageHeading eyebrow="ACCOUNT SECURITY" title="Change password" subtitle="Choose a strong password you don’t use elsewhere."/><section className="panel password-panel"><form onSubmit={submit}><label>Current password<input type="password" autoComplete="current-password" required value={currentPassword} onChange={(event) => setCurrent(event.target.value)}/></label><label>New password<input type="password" autoComplete="new-password" minLength={15} maxLength={128} required value={newPassword} onChange={(event) => setNew(event.target.value)}/><small>Use 15–128 characters. Spaces are allowed.</small></label><label>Confirm new password<input type="password" autoComplete="new-password" minLength={15} maxLength={128} required value={confirmation} onChange={(event) => setConfirmation(event.target.value)}/></label><div className="info-note"><span>ⓘ</span><p>Changing your password signs out other sessions, including this one.</p></div><button className="button button-primary" disabled={busy}>{busy ? "Updating…" : "Update password"}</button></form></section></>;
}

function PageHeading({ eyebrow, title, subtitle, action }: { eyebrow: string; title: string; subtitle?: string; action?: ReactNode }) { return <div className="page-heading"><div><div className="eyebrow">{eyebrow}</div><h1>{title}</h1>{subtitle && <p>{subtitle}</p>}</div>{action && <div className="heading-action">{action}</div>}</div>; }
function Loading({ title }: { title: string }) { return <div className="loading-block"><span className="spinner"/><p>{title}</p></div>; }
function RetryPanel({ onRetry }: { onRetry: () => void }) { return <div className="empty-state"><h3>We couldn’t load this right now</h3><p>Your session is still active. Try again in a moment.</p><button className="button button-secondary" onClick={onRetry}>Try again</button></div>; }
function NotFound({ onNavigate }: { onNavigate: (path: string) => void }) { return <div className="empty-state"><h3>Page not found</h3><button className="button button-secondary" onClick={() => onNavigate("/contributor/dashboard")}>Back to overview</button></div>; }

createRoot(document.getElementById("root")!).render(<App/>);
