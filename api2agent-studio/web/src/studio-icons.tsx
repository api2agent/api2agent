import type { ReactNode } from 'react'

const drawings = {
  terminal: <><rect x="2" y="4" width="20" height="16" rx="3"/><path d="m6 9 3 3-3 3m6 0h5"/></>,
  chat: <><path d="M5 4h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-9l-6 3v-3a2 2 0 0 1-1-2V6a2 2 0 0 1 2-2Z"/><path d="M7.5 11h.1m4.4 0h.1m4.4 0h.1"/></>,
  mail: <><rect x="2" y="5" width="20" height="14" rx="2"/><path d="m3 6 9 7 9-7"/></>,
  github: <path fill="currentColor" stroke="none" d="M12 1.5a10.5 10.5 0 0 0-3.32 20.46c.53.1.72-.23.72-.5l-.01-1.96c-2.92.63-3.54-1.24-3.54-1.24-.48-1.22-1.17-1.54-1.17-1.54-.96-.66.07-.65.07-.65 1.06.08 1.61 1.08 1.61 1.08.94 1.6 2.46 1.14 3.06.87.1-.68.37-1.14.67-1.4-2.33-.26-4.78-1.17-4.78-5.19 0-1.15.41-2.08 1.08-2.81-.11-.27-.47-1.34.1-2.78 0 0 .88-.28 2.89 1.07a10 10 0 0 1 5.25 0c2-1.35 2.88-1.07 2.88-1.07.58 1.44.22 2.51.11 2.78.67.73 1.08 1.66 1.08 2.81 0 4.03-2.45 4.92-4.79 5.18.38.33.72.97.72 1.95l-.01 2.9c0 .28.19.61.73.5A10.5 10.5 0 0 0 12 1.5Z"/>,
  columns: <><rect x="3" y="4" width="18" height="16" rx="2"/><path d="M12 4v16"/></>,
  rows: <><rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 12h18"/></>,
  copy: <><rect x="8" y="8" width="12" height="13" rx="2"/><path d="M15 5V4a1 1 0 0 0-1-1H5a2 2 0 0 0-2 2v10a1 1 0 0 0 1 1h1"/></>,
  heart: <path d="M20.4 4.8a5 5 0 0 0-7.1 0L12 6.1l-1.3-1.3a5 5 0 0 0-7.1 7.1L12 20.3l8.4-8.4a5 5 0 0 0 0-7.1Z"/>,
  upload: <><path d="M12 16V3m-5 5 5-5 5 5"/><path d="M3 15v4a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-4"/></>,
  file: <><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8Z"/><path d="M14 2v6h6M8 13h8m-8 4h6"/></>,
  check: <path d="m5 12 4 4L19 6"/>,
  box: <><path d="m12 3 8 4.5v9L12 21l-8-4.5v-9Z"/><path d="m4 7.5 8 4.5 8-4.5M12 12v9m-4-16 8 4.5"/></>,
  plug: <><path d="M8 3v5m8-5v5M5 8h14m-12 0v3a5 5 0 0 0 10 0V8m-5 8v5"/></>,
  shield: <><path d="m12 2 8 3v7c0 4.1-3.4 7.4-8 10-4.6-2.6-8-5.9-8-10V5Z"/><path d="m8.5 12 2.4 2.4 4.6-4.8"/></>,
  play: <path d="m8 5 11 7-11 7Z"/>,
  chevron: <path d="m9 6 6 6-6 6"/>,
  lock: <><rect x="5" y="10" width="14" height="10" rx="2"/><path d="M8 10V7a4 4 0 1 1 8 0v3m-4 4v2"/></>,
  warning: <><path d="M10.3 4.1 2.4 18a1.4 1.4 0 0 0 1.2 2h16.8a1.4 1.4 0 0 0 1.2-2L13.7 4.1a2 2 0 0 0-3.4 0Z"/><path d="M12 9v4m0 3h.01"/></>,
  link: <><path d="M10 13a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1.2 1.2"/><path d="M14 11a4 4 0 0 0-5.7 0l-3 3a4 4 0 1 0 5.7 5.7l1.2-1.2"/></>,
  search: <><circle cx="10.5" cy="10.5" r="5.5"/><path d="m15 15 4 4"/></>,
  key: <><circle cx="8" cy="10" r="4"/><path d="M12 10h8v4m-4-4v2"/></>,
  mcp: <><rect x="6" y="6" width="12" height="12" rx="2"/><path d="M9 3v3m6-3v3M9 18v3m6-3v3M3 9h3m-3 6h3m12-6h3m-3 6h3m-11-5 4 4m0-4-4 4"/></>,
  a2a: <><circle cx="6" cy="6" r="2.5"/><circle cx="18" cy="18" r="2.5"/><path d="M8.5 6H16a3 3 0 0 1 0 6H8a3 3 0 0 0 0 6h7.5"/></>,
  download: <><path d="M12 3v12m-5-5 5 5 5-5M4 16v3a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-3"/></>,
  settings: <><path d="M4 6h16M4 12h16M4 18h16"/><path d="M8 4v4m8 2v4m-5 2v4"/></>,
  x: <path d="m6 6 12 12m0-12L6 18"/>,
  activity: <path d="M3 12h4l3-6 4 12 3-6h4"/>,
  reset: <><path d="M4 11a8 8 0 1 1 2 6m-2-6V5m0 6h6"/></>,
} satisfies Record<string, ReactNode>

export type StudioIconName = keyof typeof drawings

export function StudioIcon({ name, className = 'studio-icon' }: { name: StudioIconName; className?: string }) {
  return <svg className={className} width="24" height="24" viewBox="0 0 24 24" aria-hidden="true" focusable="false"
    fill="none" stroke="currentColor" strokeWidth="1.75" strokeLinecap="round" strokeLinejoin="round">{drawings[name]}</svg>
}
