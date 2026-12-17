# Generative UI in AnyChat

Components are rendered from the assistant's stored Markdown. The source of a closed block stays in history, exports and backups. Control edits and quiz answers live in the open message. Code and diagrams can be saved from the message.

## Data colors

Plot colors, diagram accents and map markers have a dedicated palette. Material 3 supplies the card, controls, axis labels and grid styling. Color fields accept `#RRGGBB` or `#RGB`, with an optional `#`.

| Format | Color fields |
| --- | --- |
| `anychat-chart` | Use `series[].color` for a line, bar, scatter or histogram series. The top-level `colors` array sets colors by series or pie slice. In heatmaps it defines an ordered gradient from low to high, with optional per-row `series[].color` for the high end. |
| `anychat-math` | Each function, point and shape accepts `color`. A point can omit `label`. |
| `mermaid` | Use standard `style` / `classDef` declarations or provide a JSON block such as `{"source":"flowchart LR\nA-->B","colors":["#1261BD","#B84608"]}`. |
| `anychat-ui` | Map markers accept optional `color` and `description` alongside `lat`, `lon` and `label`. |
| `svg` | Explicit or inherited fills, strokes and local gradients are preserved. Local shapes with implicit paint get palette colors. |

## Charts

`anychat-chart` continues to accept the original line, bar and pie schemas. Scatter charts use a shared numeric `x` array. Heatmaps use series for rows and labels for columns. Raw histograms accept series of samples and optionally `bins`. Axis names are `xLabel` and `yLabel`. Numeric axes support optional `min`, `max` and `ticks` inside `xAxis` or `yAxis`. Tapping or hovering on a chart selects the data shown under the plot. The data action opens all values. Heatmaps show readable values and a color scale. Swipe horizontally across wide heatmaps to see more columns while the row labels stay visible.

```anychat-chart
{"type":"histogram","title":"Waiting times","xLabel":"Minutes","bins":5,"series":[{"name":"Samples","values":[1,2,2,3,5,8,9]}]}
```

## Diagrams and math

Use a `mermaid` fence for flowcharts, sequence, class, ER, mind-map and state diagrams. The app bundles Mermaid and renders them offline. Pinch to zoom, open the diagram full screen, or save it as a padded PNG. Switch to Code to see the original block. A diagram with an unsupported or invalid declaration shows its original source.

LaTeX supports inline `$…$` or `\(…\)` and display `$$…$$` or `\[…\]`. Wide equations scroll horizontally.

```anychat-math
{"title":"Compare two functions","bounds":[-4,4,-6,6],"functions":[{"label":"y = ax²","formula":"a*x^2","color":"#1261BD"},{"label":"y = x","formula":"x","color":"#B84608"}],"coefficients":[{"name":"a","min":-2,"max":2,"value":1}],"points":[{"label":"Origin","x":0,"y":0}],"shapes":[{"type":"circle","center":[0,0],"radius":1}]}
```

The coordinate plane uses the fixed bounds [xMin, xMax, yMin, yMax] from the model. Swiping over it scrolls the conversation. Tap a function in the legend to toggle it. Switch to Code to see the original JSON. Use explicit multiplication in formulas. Supported operations include `+`, `-`, `*`, `/`, `%`, `^`, parentheses, `pi`, `e`, and ordinary trigonometric, logarithmic and rounding functions. Shape types are `segment`, `polyline`, `polygon`, `circle` and `ellipse`. SVG fences accept self-contained vector shapes, paths and local gradients.

## Native components

JSON goes in an `anychat-ui` fence as `{"version":1,"root":{...}}`. A block can nest text, cards, columns, lists, tabs, forms, tables and controls. Slider and numeric input IDs can be used in calculators, simulations or progress bindings. Quizzes select a zero-based answer and include feedback text. Actions can reset local state, set one declared control, or copy a supplied string after a tap.

```anychat-ui
{
  "version": 1,
  "root": {
    "type": "card",
    "title": "Motion",
    "children": [
      {
        "type": "simulation",
        "title": "Distance in metres",
        "formula": "speed*time",
        "inputs": [
          {"type":"slider","id":"speed","label":"Speed (m/s)","min":0,"max":20,"step":1,"value":4},
          {"type":"input","id":"time","label":"Time (s)","numeric":true,"value":3}
        ]
      },
      {"type":"button","label":"Reset values","action":{"type":"reset"}}
    ]
  }
}
```

Galleries use HTTPS images loaded after a tap. Maps load country outlines and progressively add finer boundaries and city labels as you zoom. The initial view fits the markers and groups nearby points. Tap a marker to see its label, coordinates and any supplied description. All map geometry and labels are available offline. Form values stay in the message and can be inspected with the form's button.

## Bundled assets

- Mermaid 11.17.2 is bundled from the npm package with esbuild 0.28.2, using a browser IIFE `AnyChatMermaid` with a default export, target Chrome 90, minification and inline dependency license notices at the end. The asset is compressed with `gzip -n -9`. The Android renderer provides an offline WebView with network access and file access disabled.
- `world-overview.json.gz` and `world-detail.json.gz` contain Natural Earth v5.1.2 country outlines at 1:110m and 1:50m respectively. The detailed layer includes selected populated places. `scripts/package_world_map.py` builds the assets from `ne_110m_admin_0_countries.geojson`, `ne_50m_admin_0_countries.geojson`, and `ne_50m_populated_places_simple.geojson`. [Natural Earth data and terms](https://www.naturalearthdata.com/about/terms-of-use/)
