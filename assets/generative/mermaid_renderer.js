const mermaid = AnyChatMermaid.default;
window.anyChatResult = null;

window.anyChatRender = async function (source, dark) {
  window.anyChatResult = null;
  try {
    if (typeof globalThis.structuredClone !== 'function') {
      globalThis.structuredClone = (object) => JSON.parse(JSON.stringify(object));
    }
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      theme: dark ? 'dark' : 'neutral',
      htmlLabels: false,
      flowchart: { htmlLabels: false },
      maxTextSize: 12000,
      maxEdges: 180,
      suppressErrorRendering: true
    });
    const result = await mermaid.render('anychat-diagram', source);
    const documentSvg = new DOMParser().parseFromString(result.svg, 'image/svg+xml');
    const svg = documentSvg.documentElement;
    if (svg.localName !== 'svg') throw new Error('Invalid SVG');
    for (const element of svg.querySelectorAll('script, foreignObject, image, iframe, object, a, use')) {
      element.remove();
    }
    const box = (svg.getAttribute('viewBox') || '').trim().split(/[\s,]+/).map(Number);
    if (box.length !== 4 || !box.every(Number.isFinite) || box[2] < 1 || box[3] < 1) {
      throw new Error('Invalid diagram size');
    }
    const scale = Math.min(2.5, 2560 / Math.max(box[2], box[3]));
    const width = Math.max(1, Math.round(box[2] * scale));
    const height = Math.max(1, Math.round(box[3] * scale));
    svg.setAttribute('width', width);
    svg.setAttribute('height', height);
    svg.style.removeProperty('max-width');
    const url = URL.createObjectURL(new Blob(
      [new XMLSerializer().serializeToString(svg)],
      { type: 'image/svg+xml;charset=utf-8' }
    ));
    try {
      const image = new Image();
      await new Promise((resolve, reject) => {
        image.onload = resolve;
        image.onerror = reject;
        image.src = url;
      });
      const canvas = document.createElement('canvas');
      canvas.width = width;
      canvas.height = height;
      const context = canvas.getContext('2d');
      context.drawImage(image, 0, 0, width, height);
      window.anyChatResult = canvas.toDataURL('image/png').split(',')[1] || '!';
    } finally {
      URL.revokeObjectURL(url);
    }
  } catch (_) {
    document.body.textContent = '';
    window.anyChatResult = '!';
  }
};
