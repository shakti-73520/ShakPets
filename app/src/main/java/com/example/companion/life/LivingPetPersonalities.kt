/*
 * Copyright (C) 2026 AntiGem Pet Standalone Contributors
 * Licensed under the GNU General Public License v3.0 (GPLv3).
 * See LICENSE in the project root for full license text.
 */
package com.example.companion.life

import androidx.compose.ui.graphics.Color
import com.example.pet.PetKind
import kotlin.random.Random

/**
 * Distinct per-pet personality copy & visual style for bathroom behaviours, poke zones,
 * feeding moods, cleanliness reactions, and daily-life quirks across all 8 built-in pets + Picture Packs.
 */
data class PetLivingPersonality(
    val streamColor: Color,
    val puddleColor: Color,
    val puddleHighlight: Color,
    val peeSpotSeekLines: List<String>,
    val peeFinishLines: List<String>,
    val poopSeekLines: List<String>,
    val poopFinishLines: List<String>,
    val cleanLines: List<String>,
    val messyLines: List<String>,
    val headPatLines: List<String>,
    val bellyTickleLines: List<String>,
    val sideOrTailPokeLines: List<String>,
    val pickyFullLines: List<String>,
    val hiccupLine: String,
    val sneezeLine: String,
    val shiverLine: String,
    val groomLine: String,
    val stumbleLine: String,
    val wakeupStretchLine: String
)

object LivingPetPersonalities {

    fun forKind(kind: PetKind): PetLivingPersonality = when (kind) {
        PetKind.GEMMY -> PetLivingPersonality(
            streamColor = Color(0xFFFFEE88),
            puddleColor = Color(0xFFE6D466),
            puddleHighlight = Color(0xFFFFF8BF),
            peeSpotSeekLines = listOf("O-oh… excuse me! 💎💦", "Gotta find a quiet corner! 😳"),
            peeFinishLines = listOf("*sparkly wiggle* All better! ✨", "Phew! Don't look! 🫣✨"),
            poopSeekLines = listOf("Hold on… tummy rumble! 😳", "Excuse me a second… 💎"),
            poopFinishLines = listOf("Ta-da? …Please tap to clean! 🫣", "Eep! Tidy time? ✨"),
            cleanLines = listOf("Sparkling clean! Thank you! 💎💖", "So fresh! You're the best! ✨"),
            messyLines = listOf("Um… it's a little messy over there… 😅", "Could you tidy up? 🧹✨"),
            headPatLines = listOf("Head pats give me crystal sparkles! ✨", "Hehe, gentle pats! 💜"),
            bellyTickleLines = listOf("Hehe! My tummy tickles! 😆", "Crystal belly giggles! ✨"),
            sideOrTailPokeLines = listOf("Boop! My star antenna jingled! ⭐", "Hey, that tickles my side! 😄"),
            pickyFullLines = listOf("I'm super full of starlight! ⭐", "Maybe later, tummy is happy! 😊"),
            hiccupLine = "*hic!* Oops, sparkly hiccup! ✨",
            sneezeLine = "*achoo!* Crystal dust everywhere! ✨",
            shiverLine = "Brr… even gems get chilly! ❄️",
            groomLine = "*polishes star antenna* ✨",
            stumbleLine = "Whoa— *boing!* Meant to do that! 😅",
            wakeupStretchLine = "*biiig gem stretch* Ready! 🌟"
        )
        PetKind.KITSU -> PetLivingPersonality(
            streamColor = Color(0xFFFFE57F),
            puddleColor = Color(0xFFE3BE52),
            puddleHighlight = Color(0xFFFFF4B8),
            peeSpotSeekLines = listOf("*sniffs corner suspiciously* 🦊", "Fox business! Look away! 🦊💦"),
            peeFinishLines = listOf("*fluffs tails* Nothing happened! 🦊✨", "*quick tail shake* Much better! 🍃"),
            poopSeekLines = listOf("*looks left, looks right* 🦊👀", "A sly fox needs privacy… 🦊"),
            poopFinishLines = listOf("Ahem. Do humans clean that? 🦊", "*swishes tails innocently* 🙈"),
            cleanLines = listOf("My territory is spotless again! 🦊✨", "Kon kon! Thank you! 💖"),
            messyLines = listOf("My fluffy nose smells a mess… 🦊💨", "Please sweep the den! 🧹"),
            headPatLines = listOf("*ear twitch* Fox pats accepted! 🦊💕", "Between the ears is best! 🥰"),
            bellyTickleLines = listOf("Yip! Belly trap activated! 😆🦊", "Kitsune giggle attack! ✨"),
            sideOrTailPokeLines = listOf("Careful—fluffy tail zone! 🦊🔥", "Hey! Don't pull my tails! 😤"),
            pickyFullLines = listOf("Too full for even inari right now! 🦊", "Save it for my next snack! ✨"),
            hiccupLine = "*yip-hic!* Fox hiccup! 🦊",
            sneezeLine = "*achoo!* Little foxfire spark! 🔥",
            shiverLine = "*wraps tails tight* Chilly! 🧣",
            groomLine = "*brushes fluffy tail* ✨",
            stumbleLine = "Tripped on my own tail! *smooth recovery* 🦊",
            wakeupStretchLine = "*fox arch stretch* Kon kon! 🦊"
        )
        PetKind.FROST -> PetLivingPersonality(
            streamColor = Color(0xFFFFF099),
            puddleColor = Color(0xFFDCE87A),
            puddleHighlight = Color(0xFFFFFFCC),
            peeSpotSeekLines = listOf("Bear emergency… waddling! 🐻‍❄️💦", "Hold my axe, gotta go! 🪓"),
            peeFinishLines = listOf("*big clumsy bear shake* Brr! 🐻‍❄️", "Oof… relief! Scarf check! 🧣"),
            poopSeekLines = listOf("Too many ice fish… 🐟😳", "Waddling to a snowbank… 🐻‍❄️"),
            poopFinishLines = listOf("Whew. That was heavy. 🐻‍❄️", "Clean up on aisle snow? ❄️"),
            cleanLines = listOf("Fresh like new snow! Thanks! ❄️💖", "Sparkly clean ice! 🐻‍❄️✨"),
            messyLines = listOf("Whoa, watch your step there! 🐻‍❄️", "Might wanna shovel that… ❄️"),
            headPatLines = listOf("*happy bear rumble* Nice pats! 🐻‍❄️", "Round ears like warm pats ❄️"),
            bellyTickleLines = listOf("Bwahaha! Polar tickles! 😆🐻‍❄️", "Stop it, I'll drop my scarf! 🧣"),
            sideOrTailPokeLines = listOf("Hey! Watching the scarf here! 🧣", "Poke! Feels like snowball taps! ❄️"),
            pickyFullLines = listOf("Bear belly is 100% stuffed! 🐟", "Time for a nap instead of snacks! 😴"),
            hiccupLine = "*burp-hic!* Ice fish hiccup! 🐻‍❄️",
            sneezeLine = "*ACHOO!* Mini snow flurry! ❄️",
            shiverLine = "Brr… even polar bears shiver sometimes! 🥶",
            groomLine = "*adjusts striped scarf* 🧣",
            stumbleLine = "Whoops—slipped on ice! *stomp!* 🐻‍❄️",
            wakeupStretchLine = "*giant bear stretch* Ready! ❄️"
        )
        PetKind.BEEP -> PetLivingPersonality(
            streamColor = Color(0xFF7CE8FF),
            puddleColor = Color(0xFF4BBCE0),
            puddleHighlight = Color(0xFFB5F4FF),
            peeSpotSeekLines = listOf("COOLANT FLUSH REQUIRED ⚙️💧", "[WARN_01]: SEEKING DRAIN_PORT 🤖"),
            peeFinishLines = listOf("DIAGNOSTIC: PRESSURE NORMAL ✅", "[CLEAN_CYCLE] BEEP BOOP! 🤖"),
            poopSeekLines = listOf("COMPRESSING_CACHE.BIN… ⚠️", "[ERR_404_WC] BUFFER FULL! 🤖"),
            poopFinishLines = listOf("PACKET DROPPED [0xPOOP] ✅", "PLEASE RUN GARBAGE_COLLECT() 🧹"),
            cleanLines = listOf("CACHE PURGED 100% ✅💖", "SYSTEM_HYGIENE = OPTIMAL! 🤖"),
            messyLines = listOf("[ALERT] TEMP_FILES DETECTED! ⚠️", "CLEANUP_DAEMON NEEDED 🤖🧹"),
            headPatLines = listOf("ANTENNA_SIGNAL BOOSTED! 📡💖", "HAPPY_CIRCUITS = TRUE 🤖"),
            bellyTickleLines = listOf("ERROR: TICKLE OVERFLOW! 😆⚡", "CHASSIS VIBRATING = HAHA 🤖"),
            sideOrTailPokeLines = listOf("PORT CHECK: USB OK ✅", "BEEP! CAREFUL WITH THE ANTENNA! ⚡"),
            pickyFullLines = listOf("BATTERY = FULL. SNACK REJECTED 🔋", "STORAGE_QUOTA EXCEEDED ✅"),
            hiccupLine = "*bzz-hic!* CLOCK_GLITCH! ⚡",
            sneezeLine = "*BZZT-CHOO!* STATIC DISCHARGE! ⚡",
            shiverLine = "CORE_TEMP LOW — WARMING UP! ⚙️",
            groomLine = "*wipes visor screen* ✨🤖",
            stumbleLine = "SERVO_SLIP! *recalibrated* ✅",
            wakeupStretchLine = "BOOTING… STRETCH.EXE DONE! 🤖"
        )
        PetKind.MOCHI -> PetLivingPersonality(
            streamColor = Color(0xFFFFEE88),
            puddleColor = Color(0xFFE5CE63),
            puddleHighlight = Color(0xFFFFF8C4),
            peeSpotSeekLines = listOf("Mrr… litter time! 🐱💦", "*sniff sniff* Where's my spot? 🐾"),
            peeFinishLines = listOf("*neat paw kick & groom* 🐱✨", "Purr… tidy cat! 🐾"),
            poopSeekLines = listOf("*curls tail up high* 🐱", "Excuse me… cat business! 🐾"),
            poopFinishLines = listOf("*tries to bury it* Tap please! 🐱", "Meow! Human, cleanup duty! 🐾"),
            cleanLines = listOf("Purrrrr! Fresh litter! 🐱💖", "*happy tail curl* Thank you! ✨"),
            messyLines = listOf("Mrr-ow! That smells un-catlike! 😿", "Human… clean that up please! 🐾"),
            headPatLines = listOf("Purrr… right behind the ears! 😽", "Mochi loves head scritches 💖"),
            bellyTickleLines = listOf("Mrrp! Belly rub or trap? Both! 😹", "*kneads paws happily* 🐾"),
            sideOrTailPokeLines = listOf("Hey! My collar bell jingled! 🔔", "*swishes cat tail* Watch it! 🐱"),
            pickyFullLines = listOf("*sniffs treat & walks away* Full! 🐱", "No milk now… maybe in 5 mins 🥛"),
            hiccupLine = "*mew-hic!* Tiny cat hiccup! 🐱",
            sneezeLine = "*pff-choo!* Cute nose twitch! 🐱",
            shiverLine = "*loafs into a warm ball* Brr 🐱",
            groomLine = "*licks paw & washes ear* 🐾",
            stumbleLine = "Missed the jump… meant to loaf! 🐱",
            wakeupStretchLine = "*biiig cat arch stretch* Mrrow~ 😽"
        )
        PetKind.CINDER -> PetLivingPersonality(
            streamColor = Color(0xFFFFB74D),
            puddleColor = Color(0xFFE68A2E),
            puddleHighlight = Color(0xFFFFDF9E),
            peeSpotSeekLines = listOf("Fire water break! 🔥💦", "Dragon needs a rock! 🐉"),
            peeFinishLines = listOf("*sizzle puff!* Whoa, warm! 🔥", "*wing shake* Dragon relieved! 🐉"),
            poopSeekLines = listOf("Too many spicy peppers… 🌶️😳", "Stand back, smoke incoming! 💨"),
            poopFinishLines = listOf("*tiny smoke puff* Oops… 🐉💨", "Charcoal nugget! Tap to clear! 🔥"),
            cleanLines = listOf("My lair gleams like treasure! 🐉💎", "All clean! Rawr! 💖"),
            messyLines = listOf("Even dragons like clean treasure! 🐉", "Ack, smoky mess there! 💨"),
            headPatLines = listOf("Careful of the tiny horns! 😊🐉", "Dragon scales like pats! 🔥"),
            bellyTickleLines = listOf("Hahaha! Watch out—I'll sneeze sparks! 🔥", "Ticklish dragon tummy! 😆"),
            sideOrTailPokeLines = listOf("My wings! Still growing! 🪽", "Hey! Don't yank the dragon tail! 🐉"),
            pickyFullLines = listOf("Flame sack full! No spicy snacks! 🌶️", "Guarding my treasure, too full! 💎"),
            hiccupLine = "*hic-puff!* Tiny smoke ring! 💨",
            sneezeLine = "*ACHOO!* Mini ember puff! 🔥",
            shiverLine = "*blows warm breath on paws* 🔥",
            groomLine = "*flaps and preens little wings* 🪽",
            stumbleLine = "*wing trip!* Landed on my feet! 🐉",
            wakeupStretchLine = "*wings wide dragon stretch* Rawr! 🐉"
        )
        PetKind.MIST -> PetLivingPersonality(
            streamColor = Color(0xFFC5B8FF),
            puddleColor = Color(0xFFA799F5),
            puddleHighlight = Color(0xFFE9E2FF),
            peeSpotSeekLines = listOf("Wait… do ghosts even pee?! 👻💦", "Ectoplasm release! Look away! 👻"),
            peeFinishLines = listOf("*spectral shimmer* Oooh, spooky! ✨", "*floats awkwardly* Nobody saw! 👻"),
            poopSeekLines = listOf("Haunted tummy ache… 👻", "Dropping a spooky ecto-orb… 🌙"),
            poopFinishLines = listOf("*phases nervously* Clean me? 👻", "Boo… it's haunting the floor! ✨"),
            cleanLines = listOf("Ecto-spotless! Spooky thanks! 👻💜", "Floating cleanly once again! ✨"),
            messyLines = listOf("A ghostly stain lingers… 👻", "Clean that ectoplasm please! 🧹"),
            headPatLines = listOf("Ooh! Your hand went right through! 👻", "Spooky gentle pats 💜"),
            bellyTickleLines = listOf("Hehe! Tickling air and sheet! 👻😆", "Floating giggles! ✨"),
            sideOrTailPokeLines = listOf("My hem rippled! Boo! 👻", "Careful, I might vanish! ☁️"),
            pickyFullLines = listOf("Too full on moonlight & candy! 🍬", "No treats—I'm watching my float! 👻"),
            hiccupLine = "*boo-hic!* Faded for a split second! 👻",
            sneezeLine = "*achoo!* Spectral mist cloud! ☁️",
            shiverLine = "Even ghosts feel a chill! 🌙",
            groomLine = "*fluffs wavy ghost hem* 👻",
            stumbleLine = "*forgot to float for 1 sec!* Boo! 😅",
            wakeupStretchLine = "*long floaty yawn-stretch* Boo~ 👻"
        )
        PetKind.LOTL -> PetLivingPersonality(
            streamColor = Color(0xFF7BE8FF),
            puddleColor = Color(0xFF53C9EA),
            puddleHighlight = Color(0xFFD6F9FF),
            peeSpotSeekLines = listOf("Blub blub… splash emergency! 🫧💦", "Need a pond corner! 💧"),
            peeFinishLines = listOf("*gill flutter!* Splashy relief! 🫧", "*happy wiggle* Clean water! 🌊"),
            poopSeekLines = listOf("Too many crunchy shrimp… 🦐😳", "Blub… holding my breath! 🫧"),
            poopFinishLines = listOf("*blows embarrassed bubble* 🫧🙈", "Blub… tap to scoop the tank! 💧"),
            cleanLines = listOf("Sparkling clean pond! Blub! 🫧💖", "Gill-shaking happiness! ✨"),
            messyLines = listOf("My water needs a scoop! 🫧💧", "Blub… something's floating there! 😅"),
            headPatLines = listOf("Smiley pats! Still smiling! 😊💗", "Blub! Head pats feel squishy! 🫧"),
            bellyTickleLines = listOf("Wiggle wiggle! Pink tummy tickles! 😆💗", "Blub-haha! Bubble giggles! 🫧"),
            sideOrTailPokeLines = listOf("Careful—feathery gills! 🌺", "Tail fin splash! 🌊"),
            pickyFullLines = listOf("No more shrimp right now! 🦐", "Just vibing in the bubbles! 🫧"),
            hiccupLine = "*blub-hic!* Popped a bubble! 🫧",
            sneezeLine = "*blub-choo!* Bubble burst! 💥🫧",
            shiverLine = "*curls gills close* Cold water! 💧",
            groomLine = "*fluffs feathery gills* 🫧",
            stumbleLine = "*belly flop wiggle!* Ta-da! 🌊",
            wakeupStretchLine = "*big axolotl fin stretch* Blub~ 💗"
        )
        PetKind.PACK -> PetLivingPersonality(
            streamColor = Color(0xFFFFEE88),
            puddleColor = Color(0xFFE5CE63),
            puddleHighlight = Color(0xFFFFF8C4),
            peeSpotSeekLines = listOf("Gotta go… excuse me! 💦", "Finding a quiet spot… 😳"),
            peeFinishLines = listOf("*shake shake* All better! ✨", "Phew! Much better! 😊"),
            poopSeekLines = listOf("Hold on… tummy rumble! 😳", "Privacy please… 🙈"),
            poopFinishLines = listOf("Oops! Tap to clean! 🧹", "Excuse me… tidy time? 😅"),
            cleanLines = listOf("All fresh and sparkling! 💖", "Thank you! ✨"),
            messyLines = listOf("It's a little messy here… 😅", "Tap to clean up! 🧹"),
            headPatLines = listOf("Pat pat! Happy buddy! 💖", "Yay, head pats! ✨"),
            bellyTickleLines = listOf("Hehe, tickles! 😆", "Stop, that tickles! 💖"),
            sideOrTailPokeLines = listOf("Boop! 👀", "Hey, what was that? 😄"),
            pickyFullLines = listOf("Too full right now! 😊", "Maybe a treat later! ✨"),
            hiccupLine = "*hic!* Oops! 😅",
            sneezeLine = "*achoo!* 🤧",
            shiverLine = "Brr… chilly! ❄️",
            groomLine = "*neat little groom* ✨",
            stumbleLine = "Whoops! *recovers smoothly* 😅",
            wakeupStretchLine = "*biiig stretch* Ready! 🌟"
        )
    }

    fun pick(list: List<String>): String = list[Random.nextInt(list.size)]
}
