import { Link } from 'react-router-dom'

export function BrandMark() {
  return (
    <span className="brand-mark" aria-hidden="true">
      <svg viewBox="0 0 32 32" focusable="false">
        <path d="M8 25V7h8a6 6 0 0 1 0 12H8" />
        <path className="brand-vane" d="m20 10 7-4v9z" />
      </svg>
    </span>
  )
}

export function BrandLockup({ to, className = '', onClick }) {
  return (
    <Link className={`brand-lockup ${className}`.trim()} to={to} onClick={onClick} aria-label="Patchvane home">
      <BrandMark />
      <span>Patchvane<span className="brand-product">CODE REVIEW</span></span>
    </Link>
  )
}
