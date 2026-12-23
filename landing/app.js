// copy buttons for code blocks
document.querySelectorAll('pre').forEach((pre) => {
  const button = document.createElement('button');
  button.className = 'copy';
  button.type = 'button';
  button.textContent = 'copy';
  button.addEventListener('click', async () => {
    try { await navigator.clipboard.writeText(pre.querySelector('code').innerText); button.textContent = 'copied'; }
    catch { button.textContent = 'press ⌘/Ctrl+C'; }
    setTimeout(() => (button.textContent = 'copy'), 1500);
  });
  pre.append(button);
});
