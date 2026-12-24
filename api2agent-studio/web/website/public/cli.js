const language = document.getElementById('language')
const protocol = document.body.dataset.protocol
const convert = document.getElementById('convert')
const base = document.getElementById('controls').dataset.base
const scopes = document.querySelectorAll('#controls button')
const sources = { python: 'agent.py', java: 'src/main/java/example/agent/Agent.java', node: 'agent.mjs',
  go: 'main.go', dotnet: 'Program.cs', rust: 'src/main.rs' }

function refresh() {
  const scope = document.querySelector('#controls [aria-pressed="true"]').value
  const list = scope === 'list'
  const one = scope === 'one'
  const name = language.value
  language.disabled = list
  const target = name === 'python' ? '' : ' --language ' + name
  const selection = one ? ' --operation getOrderById --output order.zip' : ''
  convert.textContent = base + (list ? ' --list' : target + selection)
  convert.nextElementSibling.querySelector('span').textContent = 'Copy'
  document.getElementById('archive').hidden = list
  document.getElementById('listing').hidden = !list
  document.querySelectorAll('.single').forEach(node => { node.hidden = !one })
  document.querySelectorAll('.multi').forEach(node => { node.hidden = one })
  document.getElementById('zip').textContent = one ? 'order.zip' : protocol + '-' + name + '.zip'
  const main = document.getElementById('main')
  main.textContent = sources[name].replace('src/main/java/example/agent/', 'src/\u2026/')
  main.title = sources[name]
  document.getElementById('count').textContent = list ? '19 eligible' : one ? '1 project' : '19 projects'
  document.getElementById('hint').textContent = list ? 'Lists IDs and exclusions without creating a ZIP.' :
    one ? 'Only getOrderById. Open README.md at the ZIP root.' : 'Unzip and open the README in any project folder.'
}

for (const button of scopes) {
  button.addEventListener('click', () => {
    for (const other of scopes) other.setAttribute('aria-pressed', String(other === button))
    refresh()
  })
}
function measure(name) {
  window.dispatchEvent(new CustomEvent('api2agent:usage', {
    detail: { name, protocol: protocol.toUpperCase(), language: language.value }
  }))
}

language.addEventListener('change', () => {
  refresh()
  measure('language_selected')
})
document.getElementById('controls').hidden = false
refresh()

for (const box of document.querySelectorAll('.command')) {
  const button = box.querySelector('button')
  button.hidden = false
  const label = button.querySelector('span')
  label.setAttribute('aria-live', 'polite')
  const command = box.querySelector('code')
  let reset
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(command.textContent)
      if (command.id === 'install') measure('cli_install_copied')
      label.textContent = 'Copied'
    } catch {
      const range = document.createRange()
      range.selectNodeContents(command)
      const selection = window.getSelection()
      selection.removeAllRanges()
      selection.addRange(range)
      label.textContent = 'Selected'
    }
    clearTimeout(reset)
    reset = setTimeout(() => { label.textContent = 'Copy' }, 1800)
  })
}
