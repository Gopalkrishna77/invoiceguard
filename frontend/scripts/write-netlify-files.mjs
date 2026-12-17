// Writes Netlify's proxy and security-header files into dist/ after a build.
// They depend on the API address, which netlify.toml cannot read from the environment.
import { writeFileSync } from 'node:fs'

const value = process.env.VITE_API_ORIGIN

if (!value) {
  if (process.env.NETLIFY) {
    console.error('VITE_API_ORIGIN must be set in the Netlify environment variables.')
    process.exit(1)
  }
  console.log('VITE_API_ORIGIN is not set, so no Netlify files were written.')
  process.exit(0)
}

const url = new URL(value)
if (url.protocol !== 'https:' || value !== url.origin) {
  console.error('VITE_API_ORIGIN must look like https://your-api.example.com with nothing after it.')
  process.exit(1)
}

writeFileSync('dist/_redirects', `/api/*  ${url.origin}/api/:splat  200!\n/*  /index.html  200\n`)

// Netlify's free plan adds a small badge to every page, drawn by one inline script and one inline
// style. Allowing exactly those two by fingerprint keeps all other inline code blocked. If Netlify
// changes the badge, the browser console shows the new fingerprints.
const badgeScript = "'sha256-BkKP2XO6WOEc3kXOiLr2ZoY83hamalKjPY9xBcbXVuw='"
const badgeStyle = "'sha256-klHda066LIlIo80KBPffD41FmhyW0AyzATtgqLvl6lc='"

const csp = [
  "default-src 'self'",
  `script-src 'self' ${badgeScript}`,
  `style-src 'self' ${badgeStyle}`,
  `connect-src 'self' ${url.origin}`,
  "img-src 'self' data:",
  "object-src 'none'",
  "base-uri 'self'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ')

writeFileSync(
  'dist/_headers',
  `/*
  Content-Security-Policy: ${csp}
  Strict-Transport-Security: max-age=31536000
  X-Content-Type-Options: nosniff
  Referrer-Policy: strict-origin-when-cross-origin
  Permissions-Policy: camera=(), microphone=(), geolocation=()
/assets/*
  Cache-Control: public, max-age=31536000, immutable
`,
)
console.log(`Netlify files written for ${url.origin}`)
