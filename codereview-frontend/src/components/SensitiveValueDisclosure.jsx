import { useState } from 'react'

export default function SensitiveValueDisclosure({ value, heading, description, onClose }) {
  const [visible, setVisible] = useState(false)
  const [copied, setCopied] = useState(false)
  async function copy() {
    try {
      await navigator.clipboard.writeText(value)
      setCopied(true)
    } catch {
      setCopied(false)
    }
  }
  return <section className="secret-panel" aria-label="One-time secret">
    <div className="secret-heading"><div><div className="eyebrow">Shown once</div><h2>{heading}</h2></div><button className="icon-button" type="button" aria-label="Clear secret" onClick={onClose}>×</button></div>
    <p>{description}</p>
    <div className="secret-value"><code>{visible ? value : '••••••••••••••••••••••••••••••••'}</code><button className="button button-quiet" type="button" onClick={() => setVisible((shown) => !shown)}>{visible ? 'Hide' : 'Reveal'}</button><button className="button button-secondary" type="button" onClick={copy}>{copied ? 'Copied' : 'Copy'}</button></div>
    <span className="helper-text">This value is held only in the current page memory and is cleared when closed or when you leave this page.</span>
  </section>
}
