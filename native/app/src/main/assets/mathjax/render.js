window.anyChatMathReady = null;
window.anyChatMathResult = null;
Promise.resolve(MathJax.startup.promise).then(function () {
    window.anyChatMathReady = true;
}, function () { window.anyChatMathReady = false; });

window.anyChatMathRender = async function (formula, display, color, fontSize) {
    window.anyChatMathResult = null;
    try {
        const parent = document.getElementById('math');
        parent.textContent = '';
        parent.style.color = color;
        parent.style.fontSize = fontSize + 'px';
        const rendered = await MathJax.tex2svgPromise(formula, {display: display});
        parent.appendChild(rendered);
        const svg = rendered.querySelector('svg');
        if (!svg || rendered.querySelector('[data-mml-node="merror"]')) throw new Error('Invalid formula');
        for (const element of svg.querySelectorAll('script,foreignObject,image,iframe,object,a')) element.remove();
        for (const element of svg.querySelectorAll('*')) for (const attr of Array.from(element.attributes)) {
            if (/^on/i.test(attr.name) || ((attr.localName === 'href' || attr.name === 'xlink:href') && !attr.value.startsWith('#'))) element.removeAttribute(attr.name);
        }
        const box = (svg.getAttribute('viewBox') || '').trim().split(/[\s,]+/).map(Number);
        if (box.length !== 4 || !box.every(Number.isFinite) || box[2] <= 0 || box[3] <= 0) throw new Error('Invalid math bounds');
        const rect = svg.getBoundingClientRect();
        const cssWidth = rect.width || parseFloat(svg.getAttribute('width')) * fontSize * .5;
        const cssHeight = rect.height || cssWidth * box[3] / box[2];
        if (!Number.isFinite(cssWidth) || !Number.isFinite(cssHeight) || cssWidth <= 0 || cssHeight <= 0) throw new Error('Invalid math size');
        const pad = 2;
        const padX = box[2] * pad / cssWidth;
        const padY = box[3] * pad / cssHeight;
        box[0] -= padX; box[1] -= padY; box[2] += padX * 2; box[3] += padY * 2;
        const ratio = Math.min(window.devicePixelRatio || 1, 2200 / (cssWidth + 2 * pad), 1100 / (cssHeight + 2 * pad), Math.sqrt(500000 / ((cssWidth + 2 * pad) * (cssHeight + 2 * pad))));
        const width = Math.max(1, Math.ceil((cssWidth + 2 * pad) * ratio));
        const height = Math.max(1, Math.ceil((cssHeight + 2 * pad) * ratio));
        svg.setAttribute('viewBox', box.join(' '));
        svg.setAttribute('width', width); svg.setAttribute('height', height);
        svg.setAttribute('color', color); svg.style.color = color;
        const url = URL.createObjectURL(new Blob([new XMLSerializer().serializeToString(svg)], {type:'image/svg+xml;charset=utf-8'}));
        try {
            const image = new Image();
            await new Promise((resolve, reject) => { image.onload = resolve; image.onerror = reject; image.src = url; });
            const canvas = document.createElement('canvas');
            canvas.width = width; canvas.height = height;
            canvas.getContext('2d').drawImage(image, 0, 0, width, height);
            window.anyChatMathResult = canvas.toDataURL('image/png').split(',')[1] || '!';
        } finally { URL.revokeObjectURL(url); parent.textContent = ''; }
    } catch (_) { window.anyChatMathResult = '!'; }
};
