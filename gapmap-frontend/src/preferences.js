import { createContext, useContext, useLayoutEffect, useState } from "react";

const midnightDark = {
  base: "#101827", surface: "#1B2941", blue: "#367BFA", accent: "#73B8FF", ink: "#EAF1FF",
};

export const palettes = [
  {
    id: "white", name: "White", description: "Default GapMap appearance",
    light: { base: "#E0E5EC", surface: "#F8FAFC", blue: "#3B82F6", accent: "#1D4ED8", ink: "#2D3748" },
    dark: midnightDark,
  },
  {
    id: "midnight", name: "Midnight Blue", description: "Navy and electric blue",
    light: { base: "#F4F7FC", surface: "#FFFFFF", blue: "#367BFA", accent: "#73B8FF", ink: "#243650" },
    dark: midnightDark,
  },
  {
    id: "ocean", name: "Ocean Breeze", description: "Teal and aqua",
    light: { base: "#E8F5FA", surface: "#F7FCFD", blue: "#158AA6", accent: "#2FC3B2", ink: "#21475A" },
    dark: { base: "#102832", surface: "#193B46", blue: "#41B8C8", accent: "#77D5DC", ink: "#E0F7FA" },
  },
  {
    id: "lavender", name: "Lavender Mist", description: "Purple and lavender",
    light: { base: "#F1EEFA", surface: "#FAF8FF", blue: "#8065C5", accent: "#B09BE9", ink: "#3F365E" },
    dark: { base: "#211C32", surface: "#302744", blue: "#B09BE9", accent: "#CAB9FF", ink: "#F0EAFE" },
  },
  {
    id: "sage", name: "Sage Garden", description: "Green and sage",
    light: { base: "#EFF3EB", surface: "#F8FAF5", blue: "#618B6D", accent: "#9DBD89", ink: "#304B3D" },
    dark: { base: "#192A22", surface: "#263C30", blue: "#9DBD89", accent: "#BCDAAA", ink: "#E8F2E4" },
  },
  {
    id: "sand", name: "Warm Sand", description: "Terracotta and gold",
    light: { base: "#F8F1E5", surface: "#FFF9EF", blue: "#C57D59", accent: "#D7A84C", ink: "#554135" },
    dark: { base: "#30251F", surface: "#433229", blue: "#E5A574", accent: "#F4C789", ink: "#F8E9D8" },
  },
  {
    id: "crimson", name: "Crimson Red", description: "Crimson and soft ivory",
    light: { base: "#F5E8E6", surface: "#FFF8F4", blue: "#D95B70", accent: "#A02542", ink: "#481E2A" },
    dark: { base: "#281219", surface: "#3C1A25", blue: "#EC7189", accent: "#FFA0AE", ink: "#FFEEF0" },
  },
  {
    id: "rose", name: "Rose Pink", description: "Soft rose and blush",
    light: { base: "#F5E8EF", surface: "#FFF8FB", blue: "#BB6D94", accent: "#8B426A", ink: "#452A3C" },
    dark: { base: "#291C2A", surface: "#3D283B", blue: "#D993B6", accent: "#F0B4D0", ink: "#FCEEF6" },
  },
  {
    id: "gold", name: "Golden Yellow", description: "Warm gold and cream",
    light: { base: "#F7EED7", surface: "#FFF9EA", blue: "#B98A25", accent: "#8A5C10", ink: "#433319" },
    dark: { base: "#242019", surface: "#352D20", blue: "#D8AB49", accent: "#F5D27E", ink: "#FFF2D6" },
  },
  {
    id: "monochrome", name: "Monochrome (Black & White)", description: "Black, white, and grayscale",
    light: { base: "#ECECEC", surface: "#FAFAFA", blue: "#848484", accent: "#484848", ink: "#202020" },
    dark: { base: "#171717", surface: "#262626", blue: "#B8B8B8", accent: "#E0E0E0", ink: "#F4F4F4" },
  },
];

const defaults = { palette: "white", mode: "light" };
const ThemeContext = createContext(null);

export const ThemeProvider = ThemeContext.Provider;
export const useTheme = () => useContext(ThemeContext);

function paletteFor(id) {
  return palettes.find((palette) => palette.id === id);
}

function appearanceKey(accountId) {
  return `gapmap:appearance:user:${accountId}`;
}

function readAppearance(accountId) {
  if (accountId == null) return defaults;
  let raw;
  let legacyPalette;
  try {
    raw = localStorage.getItem(appearanceKey(accountId));
    legacyPalette = localStorage.getItem(`gapmap:theme:user:${accountId}`);
  } catch {
    return defaults;
  }
  try {
    const saved = JSON.parse(raw);
    if (saved && paletteFor(saved.palette) && ["light", "dark"].includes(saved.mode)) {
      return { palette: saved.palette, mode: saved.mode };
    }
  } catch {}

  if (!paletteFor(legacyPalette)) return defaults;
  return {
    palette: legacyPalette,
    mode: legacyPalette === "midnight" ? "dark" : "light",
    migrate: true,
  };
}

function persistAppearance(accountId, palette, mode) {
  try {
    localStorage.setItem(appearanceKey(accountId), JSON.stringify({ palette, mode }));
  } catch {}
}

function loadAppearance(accountId) {
  return { accountId, ...readAppearance(accountId), animate: false };
}

export function useAccountTheme(accountId) {
  const [saved, setSaved] = useState(() => loadAppearance(accountId));
  const current = saved.accountId === accountId ? saved : loadAppearance(accountId);
  if (current !== saved) setSaved(current);

  const { palette, mode, animate, migrate } = current;
  useLayoutEffect(() => {
    const root = document.documentElement;
    const colors = paletteFor(palette)[mode];
    root.toggleAttribute("data-theme-transition", animate);
    root.dataset.theme = mode;
    if (palette === "white" && mode === "light") {
      delete root.dataset.palette;
      Object.keys(colors).forEach((name) => root.style.removeProperty(`--${name}`));
    } else {
      root.dataset.palette = palette;
      Object.entries(colors).forEach(([name, color]) => root.style.setProperty(`--${name}`, color));
    }
    document.querySelector('meta[name="theme-color"]')?.setAttribute("content", colors.base);
    if (migrate) persistAppearance(accountId, palette, mode);
  }, [accountId, palette, mode, animate, migrate]);

  function updateAppearance(nextPalette, nextMode) {
    if (accountId == null || (nextPalette === palette && nextMode === mode)) return;
    persistAppearance(accountId, nextPalette, nextMode);
    setSaved({ accountId, palette: nextPalette, mode: nextMode, animate: true });
  }

  return {
    palette,
    mode,
    canSelect: accountId != null,
    selectPalette: (id) => updateAppearance(id, mode),
    toggleTheme: () => updateAppearance(palette, mode === "dark" ? "light" : "dark"),
  };
}
