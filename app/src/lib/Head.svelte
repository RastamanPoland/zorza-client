<script>
  // Twarz ze skina: warstwa podstawowa i czapka/włosy. skin: { image, legacy }
  let { skin } = $props();
  let rows = $derived(skin.legacy ? 4 : 8); // stare skiny mają 64×32 piksele
  let y = $derived((100 * 1) / (rows - 1));
</script>

<span class="face" style:background-image="url({skin.image}), url({skin.image})" style:background-size="800% {rows * 100}%" style:background-position="{500 / 7}% {y}%, {100 / 7}% {y}%"></span>

<style>
  .face { position: absolute; inset: 0; image-rendering: pixelated; background-repeat: no-repeat; }
</style>
