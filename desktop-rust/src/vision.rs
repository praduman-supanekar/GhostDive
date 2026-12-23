use base64::Engine;
use image::imageops::FilterType;
use image::{DynamicImage, GenericImageView, ImageFormat, Rgb, RgbImage};
use serde::{Deserialize, Serialize};
use std::io::Cursor;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UiBox {
    pub id: usize,
    pub label: String,
    pub x: u32,
    pub y: u32,
    pub w: u32,
    pub h: u32,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct DiffRegion {
    pub x: u32,
    pub y: u32,
    pub w: u32,
    pub h: u32,
    pub changed_pixels: usize,
}

/// Pure-Rust 3x5 tiny digit glyphs for crisp, zero-font-file Set-of-Mark badges.
const DIGITS_3X5: [[u8; 5]; 10] = [
    [0b111, 0b101, 0b101, 0b101, 0b111], // 0
    [0b010, 0b110, 0b010, 0b010, 0b111], // 1
    [0b111, 0b001, 0b111, 0b100, 0b111], // 2
    [0b111, 0b001, 0b111, 0b001, 0b111], // 3
    [0b101, 0b101, 0b111, 0b001, 0b001], // 4
    [0b111, 0b100, 0b111, 0b001, 0b111], // 5
    [0b111, 0b100, 0b111, 0b101, 0b111], // 6
    [0b111, 0b001, 0b001, 0b010, 0b010], // 7
    [0b111, 0b101, 0b111, 0b101, 0b111], // 8
    [0b111, 0b101, 0b111, 0b001, 0b111], // 9
];

fn encode_png(img: &DynamicImage) -> Result<Vec<u8>, String> {
    let mut out = Cursor::new(Vec::new());
    img.write_to(&mut out, ImageFormat::Png)
        .map_err(|e| format!("PNG encode error: {}", e))?;
    Ok(out.into_inner())
}

/// Fast pixel delta detector: returns bounding box of changed region between two PNG frames.
pub fn compute_pixel_diff(prev_png: &[u8], curr_png: &[u8]) -> Result<Option<DiffRegion>, String> {
    let a = image::load_from_memory(prev_png)
        .map_err(|e| format!("Prev image decode error: {}", e))?
        .to_rgb8();
    let b = image::load_from_memory(curr_png)
        .map_err(|e| format!("Curr image decode error: {}", e))?
        .to_rgb8();

    let w = a.width().min(b.width());
    let h = a.height().min(b.height());
    let mut min_x = w;
    let mut min_y = h;
    let mut max_x = 0u32;
    let mut max_y = 0u32;
    let mut changed = 0usize;

    for y in 0..h {
        for x in 0..w {
            let pa = a.get_pixel(x, y).0;
            let pb = b.get_pixel(x, y).0;
            let diff = (pa[0] as i16 - pb[0] as i16).abs()
                + (pa[1] as i16 - pb[1] as i16).abs()
                + (pa[2] as i16 - pb[2] as i16).abs();
            if diff > 24 {
                changed += 1;
                if x < min_x { min_x = x; }
                if y < min_y { min_y = y; }
                if x > max_x { max_x = x; }
                if y > max_y { max_y = y; }
            }
        }
    }

    if changed == 0 {
        return Ok(None);
    }
    Ok(Some(DiffRegion {
        x: min_x,
        y: min_y,
        w: (max_x - min_x) + 1,
        h: (max_y - min_y) + 1,
        changed_pixels: changed,
    }))
}

fn draw_rect_outline(img: &mut RgbImage, x: u32, y: u32, w: u32, h: u32, color: Rgb<u8>) {
    let iw = img.width();
    let ih = img.height();
    let x2 = (x + w).min(iw.saturating_sub(1));
    let y2 = (y + h).min(ih.saturating_sub(1));
    for px in x..=x2 {
        if y < ih { img.put_pixel(px, y, color); }
        if y2 < ih { img.put_pixel(px, y2, color); }
    }
    for py in y..=y2 {
        if x < iw { img.put_pixel(x, py, color); }
        if x2 < iw { img.put_pixel(x2, py, color); }
    }
}

fn draw_badge_number(img: &mut RgbImage, bx: u32, by: u32, num: usize) {
    let text = num.to_string();
    let scale = 2u32;
    let badge_w = (text.len() as u32) * (4 * scale) + 4;
    let badge_h = (5 * scale) + 4;
    let iw = img.width();
    let ih = img.height();

    for dy in 0..badge_h {
        for dx in 0..badge_w {
            let px = bx + dx;
            let py = by + dy;
            if px < iw && py < ih {
                img.put_pixel(px, py, Rgb([220, 38, 38])); // High-contrast red badge
            }
        }
    }

    for (idx, ch) in text.chars().enumerate() {
        if let Some(d) = ch.to_digit(10) {
            let glyph = DIGITS_3X5[d as usize];
            let gx = bx + 2 + (idx as u32) * (4 * scale);
            let gy = by + 2;
            for (row, bits) in glyph.iter().enumerate() {
                for col in 0..3u32 {
                    if (bits >> (2 - col)) & 1 == 1 {
                        for sy in 0..scale {
                            for sx in 0..scale {
                                let px = gx + col * scale + sx;
                                let py = gy + (row as u32) * scale + sy;
                                if px < iw && py < ih {
                                    img.put_pixel(px, py, Rgb([255, 255, 255]));
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/// Renders Set-of-Mark ([1][2][3]) numbered bounding boxes onto a PNG screenshot.
pub fn render_set_of_mark(png_bytes: &[u8], boxes: &[UiBox]) -> Result<Vec<u8>, String> {
    let mut rgb = image::load_from_memory(png_bytes)
        .map_err(|e| format!("SoM image decode error: {}", e))?
        .to_rgb8();

    for b in boxes.iter().take(60) {
        draw_rect_outline(&mut rgb, b.x, b.y, b.w, b.h, Rgb([239, 68, 68]));
        draw_badge_number(&mut rgb, b.x, b.y, b.id);
    }

    encode_png(&DynamicImage::ImageRgb8(rgb))
}

/// Crops around (cx, cy) with given radius, zooms 4x, and draws a precision sniper crosshair.
pub fn crop_sniper_zoom_4x(
    png_bytes: &[u8],
    cx: u32,
    cy: u32,
    radius: u32,
) -> Result<Vec<u8>, String> {
    let img = image::load_from_memory(png_bytes)
        .map_err(|e| format!("Sniper decode error: {}", e))?;
    let (iw, ih) = img.dimensions();
    let r = radius.clamp(8, 200);
    let x0 = cx.saturating_sub(r).min(iw.saturating_sub(1));
    let y0 = cy.saturating_sub(r).min(ih.saturating_sub(1));
    let x1 = (cx + r).min(iw);
    let y1 = (cy + r).min(ih);
    let cw = (x1.saturating_sub(x0)).max(1);
    let ch = (y1.saturating_sub(y0)).max(1);

    let cropped = img.crop_imm(x0, y0, cw, ch);
    let mut zoomed = cropped.resize_exact(cw * 4, ch * 4, FilterType::Nearest).to_rgb8();
    let zw = zoomed.width();
    let zh = zoomed.height();
    let mid_x = zw / 2;
    let mid_y = zh / 2;

    for x in 0..zw {
        zoomed.put_pixel(x, mid_y, Rgb([239, 68, 68]));
    }
    for y in 0..zh {
        zoomed.put_pixel(mid_x, y, Rgb([239, 68, 68]));
    }

    encode_png(&DynamicImage::ImageRgb8(zoomed))
}

/// Thermal-safe downscaler + Base64 JPEG encoder for low-bandwidth Vision API calls.
pub fn encode_base64_jpeg(png_bytes: &[u8], max_width: u32) -> Result<String, String> {
    let img = image::load_from_memory(png_bytes)
        .map_err(|e| format!("JPEG decode error: {}", e))?;
    let (w, h) = img.dimensions();
    let resized = if w > max_width && max_width >= 64 {
        let new_h = ((h as f64 / w as f64) * max_width as f64).round().max(64.0) as u32;
        img.resize(max_width, new_h, FilterType::Triangle)
    } else {
        img
    };
    let mut buf = Cursor::new(Vec::new());
    resized
        .write_to(&mut buf, ImageFormat::Jpeg)
        .map_err(|e| format!("JPEG encode error: {}", e))?;
    Ok(base64::engine::general_purpose::STANDARD.encode(buf.into_inner()))
}

/// Helper to create a clean synthetic PNG for automated unit tests & CI verification.
pub fn make_test_png(w: u32, h: u32, bg: [u8; 3]) -> Vec<u8> {
    let img = RgbImage::from_pixel(w, h, Rgb(bg));
    encode_png(&DynamicImage::ImageRgb8(img)).unwrap_or_default()
}
