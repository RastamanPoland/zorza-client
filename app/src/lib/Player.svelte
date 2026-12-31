<script>
  import { t } from "./i18n.svelte.js";

  // Postać gracza w 3D z samych elementów CSS. skin: { image, slim, legacy }; paused: bez ruchu, gdy działa gra
  let { skin, paused = false } = $props();

  const U = 8; // ile pikseli ekranu ma jeden piksel skina (przed powiększeniem)
  let turn = $state(-24);
  let look = $state({ x: 0, y: 0 });
  let drag = null;
  let stage;

  // [szer., wys., głęb., u, v] w pikselach skina
  function faces([w, h, d, u, v], grow) {
    const [W, H, D] = [w, h, d].map((n) => (n + grow * 2) * U);
    const side = (fw, fh, sw, sh, su, sv, transform) => {
      const [kx, ky] = [sw / fw, sh / fh];
      const height = skin.legacy ? 32 : 64;
      return `width:${sw}px;height:${sh}px;margin:${-sh / 2}px 0 0 ${-sw / 2}px;background-size:${64 * kx}px ${height * ky}px;` +
        `background-position:${-su * kx}px ${-sv * ky}px;transform:${transform}`;
    };
    return [
      side(w, h, W, H, u + d, v + d, `translateZ(${D / 2}px)`),
      side(w, h, W, H, u + 2 * d + w, v + d, `rotateY(180deg) translateZ(${D / 2}px)`),
      side(d, h, D, H, u, v + d, `rotateY(-90deg) translateZ(${W / 2}px)`),
      side(d, h, D, H, u + d + w, v + d, `rotateY(90deg) translateZ(${W / 2}px)`),
      side(w, d, W, D, u + d, v, `rotateX(90deg) translateZ(${H / 2}px)`),
      side(w, d, W, D, u + d + w, v, `rotateX(-90deg) translateZ(${H / 2}px)`),
    ];
  }

  let parts = $derived.by(() => {
    const a = skin.slim ? 3 : 4;
    const old = skin.legacy;
    // nazwa, środek x, góra y (od czubka głowy), wymiary i miejsce na skinie, miejsce drugiej warstwy
    const list = [
      ["head", 0, 0, [8, 8, 8, 0, 0], [32, 0], 0.5],
      ["body", 0, 8, [8, 12, 4, 16, 16], [16, 32], 0.25],
      ["arm-r", -(4 + a / 2), 8, [a, 12, 4, 40, 16], [40, 32], 0.25],
      ["arm-l", 4 + a / 2, 8, old ? [a, 12, 4, 40, 16] : [a, 12, 4, 32, 48], [48, 48], 0.25],
      ["leg-r", -2, 20, [4, 12, 4, 0, 16], [0, 32], 0.25],
      ["leg-l", 2, 20, old ? [4, 12, 4, 0, 16] : [4, 12, 4, 16, 48], [0, 48], 0.25],
    ];
    return list.map(([name, x, y, box, over, grow]) => ({
      name,
      style: `left:${x * U}px;top:${(y + box[1] / 2) * U}px;transform-origin:0 ${(name === "head" ? 4 : -box[1] / 2 + (name.startsWith("arm") ? 2 : 0)) * U}px`,
      base: faces(box, 0),
      over: old && name !== "head" ? [] : faces([box[0], box[1], box[2], ...over], grow),
    }));
  });

  // głowa patrzy za kursorem
  function follow(e) {
    if (drag && !e.buttons) drag = null; // przycisk puszczony poza oknem
    if (drag) {
      turn = drag.turn + (e.clientX - drag.x) * 0.7;
      return;
    }
    if (paused || !stage) return;
    const r = stage.getBoundingClientRect();
    const clamp = (n, m) => Math.max(-m, Math.min(m, n));
    look = { x: clamp((e.clientX - r.left - r.width / 2) / 14, 45), y: clamp((r.top + r.height * 0.15 - e.clientY) / 16, 25) };
  }
</script>

<svelte:window onpointermove={follow} onpointerup={() => (drag = null)} />

<div class="stage" class:paused bind:this={stage} role="img" aria-label={t("Your character", "Twoja postać")} title={t("Drag to turn", "Przeciągnij, żeby obrócić")}
  onpointerdown={(e) => { drag = { x: e.clientX, turn }; try { e.currentTarget.setPointerCapture(e.pointerId); } catch {} }}
  onpointerup={() => (drag = null)} onlostpointercapture={() => (drag = null)} ondblclick={() => (turn = -24)}>
  <div class="glow"></div>
  <div class="scale">
    <div class="figure" style:transform="rotateX(-8deg) rotateY({turn}deg)" style:--skin="url({skin.image})">
      {#each parts as p (p.name)}
        <div class="part {p.name}" style={p.style}>
          <div class="move" style:transform={p.name === "head" ? `rotateY(${look.x - turn * 0.4}deg) rotateX(${look.y}deg)` : ""} style:transform-origin={p.name === "head" ? `0 ${4 * U}px` : ""}>
            {#each p.base as style}<i {style}></i>{/each}
            {#each p.over as style}<i class="over" {style}></i>{/each}
          </div>
        </div>
      {/each}
    </div>
  </div>
</div>

<style>
  .stage { position: relative; width: calc(190px * var(--size, 1)); height: calc(300px * var(--size, 1)); cursor: grab; touch-action: none; user-select: none; }
  .stage:active { cursor: grabbing; }
  .glow { position: absolute; left: -10%; right: -10%; bottom: -4%; height: 24%; border-radius: 50%;
    background: radial-gradient(closest-side, rgba(61, 220, 151, 0.55), rgba(43, 196, 201, 0.25) 45%, transparent); filter: blur(6px); }
  .scale { position: absolute; left: 50%; top: calc(18px * var(--size, 1)); transform: scale(var(--size, 1)); perspective: 1100px; transform-style: flat; }
  .figure, .part, .move { position: absolute; transform-style: preserve-3d; }
  .figure { transform-origin: 0 128px; }
  i { position: absolute; background-image: var(--skin); background-repeat: no-repeat; image-rendering: pixelated; backface-visibility: hidden; }
  i.over { backface-visibility: visible; }
  .move { transition: transform 0.12s ease-out; }
  .arm-r { animation: swing 3.2s ease-in-out infinite alternate; }
  .arm-l { animation: swing 3.2s ease-in-out -3.2s infinite alternate; }
  .leg-r { animation: step 3.2s ease-in-out -3.2s infinite alternate; }
  .leg-l { animation: step 3.2s ease-in-out infinite alternate; }
  @keyframes swing { from { transform: rotateX(-13deg) rotateZ(var(--out, 0deg)); } to { transform: rotateX(13deg) rotateZ(var(--out, 0deg)); } }
  @keyframes step { from { transform: rotateX(-7deg); } to { transform: rotateX(7deg); } }
  .arm-r { --out: 3deg; }
  .arm-l { --out: -3deg; }
  .paused .part { animation-play-state: paused; }
  @media (prefers-reduced-motion: reduce) { .part { animation: none; } }
</style>
