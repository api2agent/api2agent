const input = document.getElementById('input')
const language = document.getElementById('language')
const protocol = document.body.dataset.protocol

function refresh() {
  document.getElementById('convert').textContent =
    'api2agent convert ' + input.value + ' --protocol ' + protocol + ' --language ' + language.value
  document.getElementById('zip').textContent = protocol + '-' + language.value + '.zip'
}

document.getElementById('controls').hidden = false
input.addEventListener('change', refresh)
language.addEventListener('change', refresh)
refresh()

for (const box of document.querySelectorAll('.command')) {
  const button = document.createElement('button')
  button.textContent = 'Copy'
  button.setAttribute('aria-live', 'polite')
  const command = box.querySelector('code')
  let reset
  button.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(command.textContent)
      button.textContent = 'Copied'
    } catch {
      const range = document.createRange()
      range.selectNodeContents(command)
      const selection = window.getSelection()
      selection.removeAllRanges()
      selection.addRange(range)
      button.textContent = 'Selected'
    }
    clearTimeout(reset)
    reset = setTimeout(() => { button.textContent = 'Copy' }, 1800)
  })
  box.append(button)
}
