---
name: Keyboard-Wander
colors:
  surface: '#f7f9fb'
  surface-dim: '#d8dadc'
  surface-bright: '#f7f9fb'
  surface-container-lowest: '#ffffff'
  surface-container-low: '#f2f4f6'
  surface-container: '#eceef0'
  surface-container-high: '#e6e8ea'
  surface-container-highest: '#e0e3e5'
  on-surface: '#191c1e'
  on-surface-variant: '#3d4947'
  inverse-surface: '#2d3133'
  inverse-on-surface: '#eff1f3'
  outline: '#6d7a77'
  outline-variant: '#bcc9c6'
  surface-tint: '#006a61'
  primary: '#00685f'
  on-primary: '#ffffff'
  primary-container: '#008378'
  on-primary-container: '#f4fffc'
  inverse-primary: '#6bd8cb'
  secondary: '#565e74'
  on-secondary: '#ffffff'
  secondary-container: '#dae2fd'
  on-secondary-container: '#5c647a'
  tertiary: '#924628'
  on-tertiary: '#ffffff'
  tertiary-container: '#b05e3d'
  on-tertiary-container: '#fffbff'
  error: '#ba1a1a'
  on-error: '#ffffff'
  error-container: '#ffdad6'
  on-error-container: '#93000a'
  primary-fixed: '#89f5e7'
  primary-fixed-dim: '#6bd8cb'
  on-primary-fixed: '#00201d'
  on-primary-fixed-variant: '#005049'
  secondary-fixed: '#dae2fd'
  secondary-fixed-dim: '#bec6e0'
  on-secondary-fixed: '#131b2e'
  on-secondary-fixed-variant: '#3f465c'
  tertiary-fixed: '#ffdbce'
  tertiary-fixed-dim: '#ffb59a'
  on-tertiary-fixed: '#370e00'
  on-tertiary-fixed-variant: '#773215'
  background: '#f7f9fb'
  on-background: '#191c1e'
  surface-variant: '#e0e3e5'
typography:
  headline-lg:
    fontFamily: Noto Sans
    fontSize: 28px
    fontWeight: '700'
    lineHeight: 36px
    letterSpacing: -0.01em
  headline-md:
    fontFamily: Noto Sans
    fontSize: 22px
    fontWeight: '600'
    lineHeight: 30px
    letterSpacing: -0.01em
  headline-sm:
    fontFamily: Noto Sans
    fontSize: 18px
    fontWeight: '600'
    lineHeight: 26px
  title-md:
    fontFamily: Noto Sans
    fontSize: 16px
    fontWeight: '600'
    lineHeight: 24px
  body-lg:
    fontFamily: Noto Sans
    fontSize: 17px
    fontWeight: '400'
    lineHeight: 26px
  body-md:
    fontFamily: Noto Sans
    fontSize: 15px
    fontWeight: '400'
    lineHeight: 22px
  body-sm:
    fontFamily: Noto Sans
    fontSize: 13px
    fontWeight: '400'
    lineHeight: 18px
  label-lg:
    fontFamily: Noto Sans
    fontSize: 15px
    fontWeight: '600'
    lineHeight: 20px
    letterSpacing: 0.01em
  label-md:
    fontFamily: Noto Sans
    fontSize: 13px
    fontWeight: '500'
    lineHeight: 18px
    letterSpacing: 0.01em
  label-sm:
    fontFamily: Noto Sans
    fontSize: 11px
    fontWeight: '500'
    lineHeight: 16px
    letterSpacing: 0.02em
rounded:
  sm: 0.25rem
  DEFAULT: 0.5rem
  md: 0.75rem
  lg: 1rem
  xl: 1.5rem
  full: 9999px
spacing:
  gutter: 1rem
  margin: 1.25rem
  space-xs: 0.25rem
  space-sm: 0.5rem
  space-md: 1rem
  space-lg: 1.5rem
  space-xl: 2rem
---

## Brand & Style

This design system shapes **Keyboard-Wander**, an Android-first, privacy-first offline Traditional Chinese Zhuyin AI keyboard. The interface is built to feel calm, trustworthy, and effortless for both younger users seeking fast AI-assisted typing and seniors who prioritize clarity, generous touch targets, and zero visual clutter.

The visual language blends **Minimalism** with **Modern Android** ergonomics:
- **Airy & Grounded:** Generous whitespace and a soft slate canvas (`#F8FAFC`) reduce eye strain during extended reading and configuration.
- **Tactile Clarity:** Crisp white cards (`#FFFFFF`) framed by subtle 1px borders (`#E2E8F0`) create clear, predictable boundaries without heavy shadows.
- **Reassuring Privacy:** A serene jade/teal-emerald accent (`#0D9488`) signals offline security, active privacy shields, and primary actions, reinforcing trust without feeling clinical.
- **High-Legibility Typography:** Deep slate ink (`#0F172A`) ensures strong contrast for Traditional Chinese characters, Zhuyin (Bopomofo) symbols, and Latin labels alike.

## Colors

The palette is intentionally restrained to maintain a calm, distraction-free environment:

- **Primary (`#0D9488`):** Serene jade/teal-emerald used for the offline privacy shield badge, active toggle switches, primary action buttons, and focus indicators.
- **Secondary (`#0F172A`):** Deep slate ink used for primary headings, Traditional Chinese body text, and Zhuyin keycap labels, delivering high contrast on light surfaces.
- **Neutral (`#F8FAFC`):** Airy off-white/soft slate used as the main app background, paired with pure white (`#FFFFFF`) for elevated cards and `#E2E8F0` for subtle 1px structural borders.

Supporting neutral tones (such as `#475569` for secondary descriptions and `#94A3B8` for disabled states or placeholders) should be derived from the slate scale to preserve visual harmony.

## Typography

**Noto Sans** is used across all typographic roles to ensure seamless pairing with Traditional Chinese (`Noto Sans TC`) and Zhuyin (Bopomofo) glyphs on Android.

- **Senior-Friendly Legibility:** Body copy defaults to `15px`–`17px` with generous line heights (`22px`–`26px`) so Traditional Chinese characters never feel cramped.
- **Clear Hierarchy:** Headings use `600`–`700` weights in deep slate (`#0F172A`), while secondary helper text uses `400` weight in muted slate.
- **Mobile-First Scale:** Headline sizes stay within `18px`–`28px` to fit comfortably on mobile screens without wrapping awkwardly.

## Layout & Spacing

The layout follows an **Android-first 4-column fluid grid** with `1rem` (`16px`) gutters and `1.25rem` (`20px`) outer screen margins. On tablets or foldables (≥600dp), the grid expands to 8 columns with `1.5rem` (`24px`) margins, keeping card widths constrained for comfortable reading.

- **Generous Breathing Room:** Cards use `1rem` to `1.5rem` internal padding (`space-md` to `space-lg`), and major sections are separated by `1.5rem` to `2rem` (`space-lg` to `space-xl`).
- **Accessible Touch Targets:** All interactive rows, toggles, and buttons maintain a minimum height of `48px` (`3rem`) with at least `0.5rem` (`space-sm`) between adjacent targets.

## Elevation & Depth

Visual hierarchy relies on **low-contrast outlines** rather than heavy drop shadows:

- **Surface Separation:** Pure white cards (`#FFFFFF`) sit directly on the soft slate background (`#F8FAFC`), defined by a crisp `1px` border in `#E2E8F0`.
- **Subtle Depth:** Shadows are omitted on standard cards and list items. Only floating elements—such as bottom sheets, keyboard preview popups, or toast notifications—use a soft, diffused ambient shadow (`0 8px 24px rgba(15, 23, 42, 0.06)`).

## Shapes

The shape language uses a **Rounded (`2`)** scale to feel approachable and modern:

- **Cards & Containers:** Use `rounded-2xl` (`1.5rem` / `24px`) for primary feature cards, privacy status banners, and keyboard preview containers.
- **Buttons & Inputs:** Use `rounded-xl` (`1rem` / `16px`) for primary action buttons and text fields, keeping them distinct from outer cards.
- **Chips & Badges:** Use pill-shaped (`9999px`) or `0.5rem` (`8px`) radii for compact status tags and Zhuyin mode indicators.

## Components

All components pair clean `1.5px`–`2px` vector line icons with high-contrast labels:

- **Buttons:** Primary buttons use `#0D9488` fill with `#FFFFFF` text (`label-lg`), `48px` minimum height, and `rounded-xl` corners. Secondary buttons use `#FFFFFF` fill with a `1px` `#E2E8F0` border and `#0F172A` text.
- **Cards:** `#FFFFFF` surface, `1px` `#E2E8F0` border, `rounded-2xl` corners, and `1rem`–`1.5rem` padding.
- **Privacy Shield Banner:** A dedicated top-level card featuring a subtle teal-tinted icon badge (`#0D9488` at 10% opacity background, `#0D9488` shield icon) confirming offline-only AI processing.
- **Lists & Settings Rows:** Minimum `56px` height with `1rem` horizontal padding, clean vector leading icons, `title-md` labels, and `body-sm` descriptions.
- **Toggles, Checkboxes & Radio Buttons:** Active states use `#0D9488` fill; inactive states use `#CBD5E1` tracks or `#E2E8F0` borders.
- **Input Fields:** `#FFFFFF` background, `1px` `#E2E8F0` border, `rounded-xl` corners, and a `2px` `#0D9488` focus ring.
- **Chips:** Compact `32px` height pills for selecting Zhuyin layouts (e.g., Standard, ETen, Hsu) or AI prediction modes, with `#0D9488` border/tint when selected.