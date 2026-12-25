export function measurementId(value = '') {
  if (value && !/^G-[A-Z0-9]{10}$/.test(value)) throw Error('Invalid API2AGENT_GA4_ID')
  return value
}

export function googleTagUrl(id, container = '') {
  const target = measurementId(id)
  if (container) {
    if (!target || !/^GTM-[A-Z0-9]{6,12}$/.test(container)) throw Error('Invalid API2AGENT_GTM_ID or missing API2AGENT_GA4_ID')
    return 'https://www.googletagmanager.com/gtm.js?id=' + container
  }
  return target ? 'https://www.googletagmanager.com/gtag/js?id=' + target : ''
}

export function eventFields(name, details) {
  if (['studio_pro_clicked', 'consulting_clicked', 'donation_clicked'].includes(name)) return {}
  if (!['A2A', 'MCP'].includes(details?.protocol)) return null
  const fields = { agent_protocol: details.protocol }
  if (['protocol_selected', 'cli_install_copied'].includes(name)) return fields
  if (!['conversion_completed', 'language_selected', 'project_download', 'code_copied'].includes(name)) return null
  if (!['python', 'java', 'node', 'go', 'dotnet', 'rust'].includes(details.language)) return null
  return { ...fields, code_language: details.language }
}
