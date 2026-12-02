<script setup lang="ts">
import { computed, useId } from 'vue'
import dagre from '@dagrejs/dagre'
import type { DesignMap } from '../../application/design-document'
const props = defineProps<{ map: DesignMap }>(),
  marker = useId().replace(/[^a-z\d-]/gi, '') + 'arrow'
const drawing = computed(() => {
  const g = new dagre.graphlib.Graph()
    .setGraph({ rankdir: 'TB', nodesep: 20, ranksep: 38, marginx: 14, marginy: 12 })
    .setDefaultEdgeLabel(() => ({}))
  const names = [...new Set(props.map.links.flat())]
  for (const [i, name] of names.entries()) {
    const len = Array.from(name).length
    g.setNode(String(i), { width: Math.max(94, Math.min(12, len) * 14 + 22), height: len > 12 ? 54 : 38 })
  }
  for (const [a, b] of props.map.links) g.setEdge(String(names.indexOf(a)), String(names.indexOf(b)))
  dagre.layout(g)
  return {
    width: g.graph().width!,
    height: g.graph().height!,
    nodes: g.nodes().map((id) => ({
      ...g.node(id),
      lines: Array.from(names[Number(id)])
        .join('')
        .match(/.{1,12}/gu)!,
    })),
    edges: g.edges().map((e) =>
      g
        .edge(e)
        .points.map((pt) => pt.x + ',' + pt.y)
        .join(' '),
    ),
  }
})
</script>
<template>
  <figure class="map">
    <figcaption>{{ map.title }}</figcaption>
    <div class="map-scroll">
      <svg
        role="img"
        :aria-label="map.title"
        :viewBox="`0 0 ${drawing.width} ${drawing.height}`"
        :style="{ width: drawing.width + 'px', height: drawing.height + 'px' }"
      >
        <title>{{ map.title }}</title>
        <desc>{{ map.links.map(([a, b]) => a + ' → ' + b).join('；') }}</desc>
        <defs>
          <marker
            :id="marker"
            viewBox="0 0 8 8"
            refX="7"
            refY="4"
            markerWidth="6"
            markerHeight="6"
            orient="auto"
          >
            <path d="M0 0 L8 4 L0 8z" fill="#638c82" />
          </marker>
        </defs>
        <polyline
          v-for="(points, i) in drawing.edges"
          :key="i"
          :points="points"
          fill="none"
          stroke="#638c82"
          stroke-width="1.6"
          :marker-end="'url(#' + marker + ')'"
        />
        <g v-for="(n, i) in drawing.nodes" :key="i">
          <rect
            :x="n.x - n.width / 2"
            :y="n.y - n.height / 2"
            :width="n.width"
            :height="n.height"
            rx="7"
            fill="#f4faf8"
            stroke="#88aa9f"
          />
          <text :x="n.x" :y="n.y - (n.lines.length - 1) * 9 + 5" text-anchor="middle">
            <tspan v-for="(l, j) in n.lines" :key="j" :x="n.x" :dy="j ? 18 : 0">{{ l }}</tspan>
          </text>
        </g>
      </svg>
    </div>
  </figure>
</template>
<style scoped>
.map {
  margin: 14px 0;
  border: 1px solid #d5e1dc;
  border-radius: 8px;
  overflow: hidden;
  background: white;
}
.map figcaption {
  padding: 7px 12px;
  color: #315f56;
  font-size: 13px;
  font-weight: 600;
  border-bottom: 1px solid #e2ebe6;
}
.map-scroll {
  overflow-x: auto;
  text-align: center;
  background: radial-gradient(#dfe7e2 0.8px, transparent 0.8px) 0 0/14px 14px;
}
.map svg {
  display: inline-block;
  max-width: none;
  vertical-align: middle;
  margin: 8px 0;
}
.map text {
  fill: #214a40;
  font:
    13px system-ui,
    sans-serif;
}
</style>
