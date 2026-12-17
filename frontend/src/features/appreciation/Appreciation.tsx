import { Checkout } from "./Checkout";
import { useEffect, useState } from "react";
import { money, usePublicData } from "./publicApi";
import type { Item, Preview } from "./publicApi";

type Props = { username: string; items: Item[]; profileReady: boolean; reload: () => void };

export function Appreciation({ username, items, profileReady, reload }: Props) {
  const [locked, lock] = useState(false);
  const [price, setPrice] = useState<Preview>();
  const [selected, select] = useState<Item>();
  const [name, setName] = useState("");
  const [phone, setPhone] = useState("");
  const [message, setMessage] = useState("");
  const [sharing, setSharing] = useState(false);
  const [whatsapp, setWhatsapp] = useState(false);
  const validPhone = /^\+91[6-9]\d{9}$/.test(phone.trim());
  const nameLength = Array.from(name.trim()).length;
  const messageLength = Array.from(message.trim()).length;
  const invalidPhone = (phone.trim() !== "" || whatsapp) && !validPhone;
  const invalid = invalidPhone || nameLength > 50 || messageLength > 250;

  return <>
    <fieldset disabled={!profileReady || locked}>
      <legend>Choose one item</legend>
      <div className="public-items">{items.map(item => <label key={item.id}>
        <input type="radio" name="appreciation" checked={selected?.id === item.id}
          onChange={() => { setPrice(undefined); select(item); }}/>
        <span className="public-tile"><span aria-hidden="true">{item.icon}</span>
          <strong>{item.name}</strong>{money(item.priceInPaise)}</span>
      </label>)}</div>
    </fieldset>
    {selected && <Price key={selected.id} item={selected} reload={reload} ready={setPrice}/>}
    <fieldset disabled={locked} className="public-details">
      <legend>Your details <span>Optional</span></legend>
      <div className="public-fields">
        <label>Name<input type="text" autoComplete="name" placeholder="Your name" value={name}
          aria-invalid={nameLength > 50} onChange={event => setName(event.target.value)}/>
          {nameLength > 50 && <span role="alert">Use up to 50 characters.</span>}</label>
        <label>Phone<input type="tel" autoComplete="tel" placeholder="+91 98765 43210" value={phone}
          aria-invalid={invalidPhone} onChange={event => setPhone(event.target.value.replace(/\s/g, ""))}/>
          {invalidPhone && <span role="alert">Enter +91 and a 10-digit mobile number.</span>}</label>
      </div>
      <label>Message <span className="public-count">{messageLength}/250</span>
        <textarea rows={3} value={message} placeholder="Write a thank-you note…" aria-invalid={messageLength > 250}
          onChange={event => setMessage(event.target.value)}/>
        {messageLength > 250 && <span role="alert">Use up to 250 characters.</span>}
      </label>
      <label className="public-check"><input type="checkbox" checked={sharing} onChange={event => setSharing(event.target.checked)}/>
        Share my details and message with the contributor</label>
      <p className="public-hint">Leave unchecked to stay anonymous. Your message will also be hidden.</p>
      <label className="public-check"><input type="checkbox" checked={whatsapp} onChange={event => setWhatsapp(event.target.checked)}/>
        Send me a WhatsApp confirmation after payment</label>
    </fieldset>
    <Checkout username={username} price={price} invalid={invalid} lock={lock}
      details={{name, phone, message}} consent={{sharingConsent: sharing, whatsappConsent: whatsapp}}/>
    {invalid && <p className="public-note">Check the highlighted details.</p>}
  </>;
}

function Price({ item, reload, ready }: { ready: (value: Preview | undefined) => void; item: Item; reload: () => void }) {
  const { result, retry } = usePublicData<Preview>("/api/v1/orders/price-preview", item.id);
  const preview = result.status === "ready" ? result.data : undefined;
  useEffect(() => {
    if (preview && preview.appreciationItemId === item.id && preview.priceInPaise === item.priceInPaise
      && preview.currency === "INR" && preview.totalPayableInPaise === preview.priceInPaise
        + preview.estimatedGatewayFeeInPaise + preview.estimatedGatewayTaxInPaise
      && [preview.priceInPaise, preview.estimatedGatewayFeeInPaise, preview.estimatedGatewayTaxInPaise,
        preview.totalPayableInPaise].every(value => Number.isSafeInteger(value) && value >= 0)) ready(preview);
    else ready(undefined);
    return () => ready(undefined);
  }, [preview, item, ready]);
  if (result.status === "loading") return <p role="status">Getting the latest price…</p>;
  if (result.status === "missing") return <div role="alert">Item unavailable. <button onClick={reload}>Refresh items</button></div>;
  if (result.status !== "ready" || result.data.appreciationItemId !== item.id || result.data.currency !== "INR"
    || ![result.data.priceInPaise, result.data.estimatedGatewayFeeInPaise, result.data.estimatedGatewayTaxInPaise,
      result.data.totalPayableInPaise].every(value => Number.isSafeInteger(value) && value >= 0)) {
    return <div role="alert">Couldn’t load the price. <button onClick={retry}>Try again</button></div>;
  }
  const price = result.data;
  if (price.priceInPaise !== item.priceInPaise) {
    return <div role="alert">The price changed. <button onClick={reload}>Refresh items</button></div>;
  }
  return <div aria-live="polite">
    <dl className="public-price">
      <div><dt>{price.name}</dt><dd>{money(price.priceInPaise)}</dd></div>
      <div><dt>Estimated gateway fee</dt><dd>{money(price.estimatedGatewayFeeInPaise)}</dd></div>
      <div><dt>Estimated tax</dt><dd>{money(price.estimatedGatewayTaxInPaise)}</dd></div>
      <div><dt>Total</dt><dd>{money(price.totalPayableInPaise)}</dd></div>
    </dl>
  </div>;
}
