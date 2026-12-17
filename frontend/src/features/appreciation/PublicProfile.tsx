import { useEffect, useState } from "react";
import { Appreciation } from "./Appreciation";
import { safeLink, usePublicData } from "./publicApi";
import type { Catalogue, Profile } from "./publicApi";
import "./appreciation.css";

export function PublicProfile({ username }: { username: string }) {
  return <div className="public-page">
    <header><span className="public-logo">byw<span>.</span></span></header>
    {/^[a-z0-9]{7,20}$/.test(username) ? <ProfilePage username={username}/> : <Missing/>}
  </div>;
}

function Missing() {
  return <main className="public-state"><h1>Contributor not found</h1><p>Check the profile link and try again.</p></main>;
}

function ProfilePage({ username }: { username: string }) {
  const profile = usePublicData<Profile>("/api/v1/public/contributors/" + username);
  const catalogue = usePublicData<Catalogue>("/api/v1/appreciation-items");
  const person = profile.result.status === "ready" ? profile.result.data : null;
  useEffect(() => {
    document.title = person ? person.fullName + " · byw" : "Public profile · byw";
    return () => { document.title = "Appreciation Platform"; };
  }, [person]);
  if (profile.result.status === "missing") return <Missing/>;
  const unavailable = profile.result.status === "error" || (person && person.username !== username);

  return <main className="public-layout">
    {unavailable ? <section className="public-card public-state" role="alert">
      <h1>Couldn’t load this profile</h1>
      <button onClick={profile.retry}>Try again</button>
    </section> : person ? <Identity profile={person}/> : <section className="public-card public-state" role="status">Loading profile…</section>}
    <section className="public-card public-gift">
      <h2>Show your appreciation</h2>
      {unavailable ? <p>Appreciations are unavailable until the profile loads.</p>
        : catalogue.result.status === "loading" ? <p role="status">Loading items…</p>
        : catalogue.result.status !== "ready" || catalogue.result.data.currency !== "INR" || !Array.isArray(catalogue.result.data.items)
          ? <div role="alert"><p>We couldn’t load the items.</p><button onClick={catalogue.retry}>Try again</button></div>
          : !catalogue.result.data.items.length ? <p>No items are available right now.</p>
          : <Appreciation username={username} items={catalogue.result.data.items} profileReady={!!person} reload={catalogue.retry}/>}
    </section>
  </main>;
}

function Identity({ profile }: { profile: Profile }) {
  const [failed, setFailed] = useState(false);
  const initials = profile.fullName.split(/\s+/).slice(0, 2).map(word => Array.from(word)[0]).join("");
  const picture = /^\/images\/contributors\/[a-f0-9-]{36}\.webp$/.test(profile.profilePictureUrl);
  return <section className="public-card public-identity">
    <svg className="public-cover" viewBox="0 0 400 156" preserveAspectRatio="xMidYMid slice" aria-hidden="true">
      <rect width="400" height="156" fill="#fae8c8"/>
      <circle cx="286" cy="64" r="37" fill="#ee9a58"/>
      <path d="M0 76Q76 32 169 96T400 65V156H0" fill="#9cbba0"/>
      <path d="M0 123Q118 150 242 100T400 90V156H0" fill="#4f8b72"/>
      <path d="M0 94Q64 83 160 130T400 112V156H0" fill="#195e4a"/>
      <path d="M84 48q9 -1 13 6q4 -10 13 -11M118 31q6 0 9 4q3 -6 9 -7" fill="none" stroke="#315844" strokeWidth="2" strokeLinecap="round"/>
    </svg>
    <div className="public-avatar">{picture && !failed
      ? <img src={profile.profilePictureUrl} alt="" onError={() => setFailed(true)}
          onLoad={({ currentTarget }) => {
            if (currentTarget.naturalWidth <= 1 || currentTarget.naturalHeight <= 1) setFailed(true);
          }}/> : initials}</div>
    <h1>{profile.fullName}</h1>
    <p className="public-handle">@{profile.username}</p>
    <span className="public-category">{profile.category.name}</span>
    {profile.biography && <p className="public-bio">{profile.biography}</p>}
    <div className="public-links">{profile.socialLinks.map(link => {
      const href = safeLink(link.url);
      return href && <a key={href} href={href} target="_blank" rel="noopener noreferrer nofollow">
        {link.displayName || link.platform} <span aria-hidden="true">↗</span></a>;
    })}</div>
  </section>;
}
