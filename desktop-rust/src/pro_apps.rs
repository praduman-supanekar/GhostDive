use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProWorkflowKind {
    Blender3D,
    PhotoEditing,
    Web3DCDP,
    FileDialogFastFill,
    GeneralDesktop,
}

pub fn detect_workflow(goal: &str) -> ProWorkflowKind {
    let g = goal.to_lowercase();
    if g.contains("blender") || g.contains(".blend") || g.contains("render 3d") || g.contains("mesh") {
        ProWorkflowKind::Blender3D
    } else if g.contains("photo to 3d") || g.contains("photo-to-3d") || g.contains("tripo") || g.contains("meshy") || g.contains("spline") {
        ProWorkflowKind::Web3DCDP
    } else if g.contains("photoshop") || g.contains("lightroom") || g.contains("gimp") || g.contains("figma") || g.contains("color grade") || g.contains("photo edit") {
        ProWorkflowKind::PhotoEditing
    } else if g.contains("upload file") || g.contains("export file") || g.contains("save as") || g.contains("open file") {
        ProWorkflowKind::FileDialogFastFill
    } else {
        ProWorkflowKind::GeneralDesktop
    }
}

pub fn shortcut_hint(kind: ProWorkflowKind, os_name: &str) -> &'static str {
    let is_mac = os_name.eq_ignore_ascii_case("macos");
    match kind {
        ProWorkflowKind::Blender3D => {
            if is_mac {
                "BLENDER_PRO (macOS): Prefer headless 'blender --background --python script.py' for 99.9% accuracy; in GUI use G/R/S transforms, Cmd+S save, Fn+F12 render."
            } else {
                "BLENDER_PRO (Win/Linux): Prefer headless 'blender --background --python script.py' for 99.9% accuracy; in GUI use G/R/S transforms, Ctrl+S save, F12 render."
            }
        }
        ProWorkflowKind::PhotoEditing => {
            if is_mac {
                "PHOTO_PRO (macOS): Use 4x Sniper Zoom for sliders/layers; Cmd+Shift+E export, Cmd+Z undo, Cmd+S save."
            } else {
                "PHOTO_PRO (Win/Linux): Use 4x Sniper Zoom for sliders/layers; Ctrl+Shift+E export, Ctrl+Z undo, Ctrl+S save."
            }
        }
        ProWorkflowKind::Web3DCDP => {
            "WEB_3D_CDP: Attach to Chrome/Edge CDP ws://127.0.0.1:9222 for direct DOM upload, prompt fill, and .glb/.obj export (0.1s, zero pixel guessing)."
        }
        ProWorkflowKind::FileDialogFastFill => {
            if is_mac {
                "FILE_DIALOG_FAST (macOS): Press Cmd+Shift+G, paste full POSIX file path directly, hit Enter (0.3s instead of clicking folders)."
            } else {
                "FILE_DIALOG_FAST (Win/Linux): Press Alt+D or Ctrl+L, paste full path directly, hit Enter (0.3s instead of clicking folders)."
            }
        }
        ProWorkflowKind::GeneralDesktop => {
            "TEXT_ONLY_FIRST: Use OS Accessibility Tree (UIA/AX/AT-SPI2) first; trigger Set-of-Mark Vision only when UI nodes < 6 or stuck."
        }
    }
}

pub fn build_blender_render_script(input_model: &str, output_png: &str, samples: u32) -> String {
    let safe_samples = samples.clamp(8, 512);
    format!(
        "import bpy\n\
         bpy.ops.wm.read_factory_settings(use_empty=True)\n\
         inp = r\"{input_model}\"\n\
         if inp.lower().endswith('.glb') or inp.lower().endswith('.gltf'):\n\
             bpy.ops.import_scene.gltf(filepath=inp)\n\
         elif inp.lower().endswith('.obj'):\n\
             bpy.ops.wm.obj_import(filepath=inp)\n\
         scene = bpy.context.scene\n\
         scene.render.engine = 'CYCLES'\n\
         scene.cycles.samples = {safe_samples}\n\
         scene.render.filepath = r\"{output_png}\"\n\
         bpy.ops.render.render(write_still=True)\n\
         print('GHOSTDIVE_BLENDER_RENDER_OK')\n"
    )
}

pub fn cdp_endpoint_url(port: u16) -> String {
    format!("http://127.0.0.1:{}/json", port)
}
