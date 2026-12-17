import { useEffect, useState } from "react";

export type Profile = {
  username: string;
  fullName: string;
  biography: string | null;
  category: { name: string };
  profilePictureUrl: string;
  socialLinks: { platform: string; url: string; displayName: string | null }[];
};
export type Item = { id: string; name: string; icon: string; priceInPaise: number };
export type Catalogue = { items: Item[]; currency: "INR" };
export type Preview = Omit<Item, "id"> & {
  appreciationItemId: string;
  estimatedGatewayFeeInPaise: number;
  estimatedGatewayTaxInPaise: number;
  totalPayableInPaise: number;
  currency: "INR";
};

type Result<T> = { status: "loading" | "missing" | "error" } | { status: "ready"; data: T };

export function usePublicData<T>(path: string, itemId?: string) {
  const [result, setResult] = useState<Result<T>>({ status: "loading" });
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), 12000);
    let current = true;
    setResult({ status: "loading" });

    async function load() {
      try {
        const response = await fetch(path, {
          signal: controller.signal,
          credentials: "omit",
          cache: "no-store",
          ...(itemId && {
            method: "POST",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ appreciationItemId: itemId })
          })
        });
        if (response.status === 404) {
          if (current) setResult({ status: "missing" });
          return;
        }
        if (!response.ok) throw new Error();
        const body = await response.json();
        if (body?.success !== true || !body.data) throw new Error();
        if (current) setResult({ status: "ready", data: body.data });
      } catch {
        if (current) setResult({ status: "error" });
      } finally {
        clearTimeout(timeout);
      }
    }
    void load();
    return () => { current = false; clearTimeout(timeout); controller.abort(); };
  }, [path, itemId, attempt]);
  return { result, retry: () => setAttempt(value => value + 1) };
}

export function safeLink(value: string) {
  try {
    const url = new URL(value);
    if (url.protocol === "https:" && !url.username && !url.password) return url.href;
  } catch {
    return undefined;
  }
}

export function money(paise: number) {
  const rupees = Math.floor(paise / 100).toLocaleString("en-IN");
  const remainder = paise % 100;
  return "₹" + rupees + (remainder ? "." + String(remainder).padStart(2, "0") : "");
}
