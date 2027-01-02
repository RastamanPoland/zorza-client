<script>
  // Proste ikony liniowe (własne, rysowane ścieżkami SVG).
  let { name, size = 20 } = $props();
  const PATHS = {
    home: "M3 11.5 12 4l9 7.5M5.5 9.5V20h5v-6h3v6h5V9.5",
    grid: "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z",
    box: "M12 3 3.5 7.5v9L12 21l8.5-4.5v-9L12 3zM3.5 7.5 12 12l8.5-4.5M12 12v9",
    stack: "M12 3 2.5 8 12 13l9.5-5L12 3zM2.5 12.5 12 17.5l9.5-5M2.5 16.5 12 21.5l9.5-5",
    terminal: "M4 5h16v14H4zM7.5 9.5l3 2.5-3 2.5M12.5 15h4",
    settings:
      "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM19.4 13.5l1.6 1.2-1.8 3.1-1.9-.6a7 7 0 0 1-1.9 1.1L15 20.4h-3.6l-.4-2.1a7 7 0 0 1-1.9-1.1l-1.9.6-1.8-3.1 1.6-1.2a7 7 0 0 1 0-2.2L4.6 9.3l1.8-3.1 1.9.6a7 7 0 0 1 1.9-1.1L10.6 3.6h3.6l.4 2.1a7 7 0 0 1 1.9 1.1l1.9-.6 1.8 3.1-1.6 1.2a7 7 0 0 1 0 2.2z",
    folder: "M3 6.5h6l2 2h10V19H3z",
    plus: "M12 5v14M5 12h14",
    edit: "M4 20h4L19 9l-4-4L4 16v4zM13.5 6.5l4 4",
    play: "M8 5v14l11-7z",
    stop: "M7 7h10v10H7z",
    copy: "M9 9h11v11H9zM5 15H4V4h11v1",
    trash: "M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13",
    download: "M12 4v11M7 10.5l5 5 5-5M4 20h16",
    news: "M5 4h14v16H5zM8.5 8.5h7M8.5 12h7M8.5 15.5h4",
    shift: "M12 4 4 12h4v7h8v-7h4L12 4z",
    bolt: "M13 3 5 13.5h6L10 21l9-11h-6.5L13 3z",
    alert: "M12 3.5 2.5 20h19L12 3.5zM12 10v4.5M12 17.2v.3",
    chevron: "M7 10l5 5 5-5",
    user: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zM4 21a8 8 0 0 1 16 0",
  };
</script>

<svg width={size} height={size} viewBox="0 0 24 24" fill={name === "play" || name === "stop" ? "currentColor" : "none"}
  stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
  <path d={PATHS[name]} />
</svg>
