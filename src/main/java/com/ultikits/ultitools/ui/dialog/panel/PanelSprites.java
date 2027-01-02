package com.ultikits.ultitools.ui.dialog.panel;

import java.util.List;
import java.util.Properties;
import org.jetbrains.annotations.ApiStatus;

/** Shared texture names from the 26.3 item models.
 * @since 7.16.0 */
@ApiStatus.Internal
@ApiStatus.Experimental
public final class PanelSprites {
    private PanelSprites() {}

    static String texture(String item, Properties atlas) {
        if (atlas.containsKey(item)) return item;
        String face = modelFace(item);
        if (atlas.containsKey(face)) return face;
        String substitute = substitute(base(item));
        String texture = atlas.containsKey(substitute) ? substitute : "barrier";
        PanelDelivery.substituted(item,texture);
        return texture;
    }

    private static String base(String item) {
        if (item.startsWith("waxed_")) return item.substring(6);
        if (item.startsWith("infested_")) return item.substring(9);
        return item;
    }

    /** Resolve the model before considering small-icon substitutes.
     * @since 7.16.0 */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public static String modelFace(String item) {
        String name = base(item);
        if (name.endsWith("_bed")) return name+"_head_up";
        if (name.endsWith("_wood")) return name.replace("_wood","_log");
        if (name.endsWith("_hyphae")) return name.replace("_hyphae","_stem");
        if (name.endsWith("_pane")) return name.substring(0,name.length()-5);
        if (name.endsWith("_carpet")) return name.equals("moss_carpet") ? "moss_block" : name.replace("_carpet","_wool");
        return blockVariant(name);
    }

    private static String blockVariant(String name) {
        for (var suffix : List.of("_slab","_stairs","_wall","_fence_gate","_fence","_button","_pressure_plate")) {
            if (name.endsWith(suffix)) return material(name.substring(0,name.length()-suffix.length()));
        }
        return modelTexture(name);
    }

    private static String modelTexture(String name) {
        return switch (name) {
            case "clock", "compass", "recovery_compass" -> name+"_00";
            case "crossbow" -> "crossbow_standby";
            case "chain" -> "iron_chain"; // Its name before 1.21.9.
            case "debug_stick" -> "stick";
            case "enchanted_golden_apple" -> "golden_apple";
            case "tipped_arrow" -> "tipped_arrow_base";
            case "light" -> "light_15";
            case "azalea", "flowering_azalea", "big_dripleaf", "small_dripleaf", "large_fern", "lilac", "peony",
                    "rose_bush", "tall_grass", "chipped_anvil", "damaged_anvil", "calibrated_sculk_sensor",
                    "cartography_table", "jukebox", "end_portal_frame", "daylight_detector" -> name+"_top";
            case "bee_nest", "beehive", "blast_furnace", "furnace", "smoker", "crafting_table", "fletching_table",
                    "smithing_table", "loom", "dispenser", "dropper", "observer", "lectern", "sunflower",
                    "command_block", "chain_command_block", "repeating_command_block" -> name+"_front";
            case "ancient_debris", "barrel", "basalt", "polished_basalt", "bone_block", "cactus", "composter",
                    "dirt_path", "enchanting_table", "grass_block", "grindstone", "hay_block", "honey_block",
                    "jigsaw", "lodestone", "mangrove_roots", "muddy_mangrove_roots", "melon", "mycelium", "piston",
                    "podzol", "pumpkin", "purpur_pillar", "quartz_block", "quartz_pillar", "reinforced_deepslate",
                    "scaffolding", "sculk_catalyst", "sculk_sensor", "sculk_shrieker", "stonecutter", "target",
                    "tnt", "ochre_froglight", "pearlescent_froglight", "verdant_froglight" -> name+"_side";
            case "chiseled_bookshelf" -> "chiseled_bookshelf_empty";
            case "crafter" -> "crafter_north";
            case "dried_ghast" -> "dried_ghast_hydration_0_north";
            case "dried_kelp_block" -> "dried_kelp_side";
            case "magma_block" -> "magma";
            case "respawn_anchor" -> "respawn_anchor_side0";
            case "shelf_mushroom" -> "shelf_mushroom_stage0";
            case "snow_block" -> "snow";
            case "sticky_piston" -> "piston_top_sticky";
            case "suspicious_sand", "suspicious_gravel" -> name+"_0";
            case "test_block" -> "test_block_start";
            case "trial_spawner" -> "trial_spawner_side_inactive";
            case "vault" -> "vault_front_off";
            default -> material(name);
        };
    }

    private static String material(String name) {
        if (name.endsWith("brick") || name.equals("deepslate_tile")) return name+"s";
        return switch (name) {
            case "acacia", "bamboo", "birch", "cherry", "crimson", "dark_oak", "jungle", "mangrove",
                    "oak", "pale_oak", "poplar", "spruce", "warped" -> name+"_planks";
            case "petrified_oak" -> "oak_planks";
            case "heavy_weighted" -> "iron_block";
            case "light_weighted" -> "gold_block";
            case "purpur" -> "purpur_block";
            case "quartz" -> "quartz_block_side";
            case "smooth_quartz" -> "quartz_block_bottom";
            case "smooth_red_sandstone" -> "red_sandstone_top";
            case "smooth_sandstone" -> "sandstone_top";
            default -> name;
        };
    }

    // Special models use entity textures. Keep a visual cue from the item or its crafting ingredients.
    private static String substitute(String name) {
        if (name.endsWith("_banner")) return name.replace("_banner","_wool");
        if (name.endsWith("copper_golem_statue")) return "copper_golem_spawn_egg";
        if (name.endsWith("_copper_chest")) return name.replace("_chest","");
        return switch (name) {
            case "chest", "trapped_chest" -> "chest_minecart";
            case "ender_chest" -> "ender_eye";
            case "copper_chest" -> "copper_block";
            case "shield" -> "iron_chestplate";
            case "player_head" -> "leather_helmet";
            case "dragon_head" -> "ender_dragon_spawn_egg";
            case "creeper_head", "piglin_head", "zombie_head" -> name.replace("_head","_spawn_egg");
            case "skeleton_skull", "wither_skeleton_skull" -> name.replace("_skull","_spawn_egg");
            case "decorated_pot" -> "flower_pot";
            default -> "barrier";
        };
    }
}
