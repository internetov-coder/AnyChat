const mermaid = AnyChatMermaid.default;
window.anyChatResult = null;

window.anyChatRender = async function (source, dark, colors) {
  window.anyChatResult = null;
  try {
    if (typeof globalThis.structuredClone !== 'function') {
      globalThis.structuredClone = (object) => JSON.parse(JSON.stringify(object));
    }
    const base = dark ? '#181b20' : '#ffffff';
    const ink = dark ? '#f5f6f8' : '#1c2026';
    const backgrounds = colors.map((color) => anyChatMix(base, color, dark ? .21 : .13));
    const labelSurface = dark ? '#252a31' : '#f8fafc';
    const themeVariables = {
      borderColorArray: colors, bkgColorArray: backgrounds,
      edgeLabelBackground: labelSurface,
      relationLabelBackground: labelSurface,
      relationLabelColor: ink,
    };
    colors.forEach((color, i) => {
      themeVariables['cScale' + i] = backgrounds[i];
      themeVariables['cScaleLabel' + i] = ink;
      themeVariables['cScalePeer' + i] = color;
    });
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      theme: dark ? 'redux-dark-color' : 'redux-color',
      themeVariables,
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
    anyChatColorNodes(svg, colors, backgrounds);
    anyChatRoundLabels(svg, labelSurface, dark ? '#424952' : '#dce2ea');
    const box = (svg.getAttribute('viewBox') || '').trim().split(/[\s,]+/).map(Number);
    if (box.length !== 4 || !box.every(Number.isFinite) || box[2] < 1 || box[3] < 1) {
      throw new Error('Invalid diagram size');
    }
    const padding = Math.max(14, Math.min(28, Math.min(box[2], box[3]) * .05));
    box[0] -= padding;
    box[1] -= padding;
    box[2] += padding * 2;
    box[3] += padding * 2;
    svg.setAttribute('viewBox', box.join(' '));
    const scale = Math.min(3, 2880 / Math.max(box[2], box[3]), Math.sqrt(4500000 / (box[2] * box[3])));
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

// Mermaid's standard diagram styles use the theme arrays for actors and
// entities. Assign the same palette to generic flowchart, class and state nodes
// while keeping inline styles and Mermaid classDef rules in control.
function anyChatColorNodes(svg, colors, backgrounds) {
  const nodes = svg.querySelectorAll('g.node:not([data-color-id])');
  if (nodes.length === 0) return;
  const rules = [];
  nodes.forEach((node, index) => {
    const i = index % colors.length;
    node.setAttribute('data-anychat-color', String(i));
    if (index < colors.length) {
      const target = '#anychat-diagram g.node[data-anychat-color="' + i + '"]';
      const shapes = ['rect', 'path', 'polygon', 'circle', 'ellipse'];
      const selectors = shapes.map((tag) => target + ' > ' + tag + ':not(.divider)')
        .concat(shapes.map((tag) => target + ' > .label-container > ' + tag));
      rules.push(selectors.join(',') + '{fill:' + backgrounds[i] + ';stroke:' + colors[i] + ';}');
    }
  });
  const style = svg.ownerDocument.createElementNS('http://www.w3.org/2000/svg', 'style');
  style.textContent = rules.join('\n');
  // Insert ahead of the renderer's styles. Explicit rules and styles still win.
  svg.insertBefore(style, svg.firstChild);
}

function anyChatRoundLabels(svg, surface, border) {
  for (const rect of svg.querySelectorAll('g.node > rect, g.node > .label-container > rect')) {
    if (!rect.hasAttribute('rx') || rect.getAttribute('rx') === '0') rect.setAttribute('rx', '7');
    if (!rect.hasAttribute('ry') || rect.getAttribute('ry') === '0') rect.setAttribute('ry', '7');
  }
  for (const rect of svg.querySelectorAll('g.edgeLabel rect.background, g.edgeLabel > rect, rect.relationshipLabelBox')) {
    rect.setAttribute('rx', '4');
    rect.setAttribute('ry', '4');
    rect.style.setProperty('fill', surface);
    rect.style.setProperty('stroke', border);
    rect.style.setProperty('stroke-width', '.65');
    rect.style.setProperty('opacity', '1');
  }
}

function anyChatMix(base, accent, fraction) {
  const channel = (hex, start) => Number.parseInt(hex.slice(start, start + 2), 16);
  return '#' + [1, 3, 5].map((start) =>
    Math.round(channel(base, start) * (1 - fraction) + channel(accent, start) * fraction)
      .toString(16).padStart(2, '0')
  ).join('');
}
