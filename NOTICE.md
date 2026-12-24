# Copyright and third-party notices

Copyright © 2026 tifisht. The simulator's original code and documentation use the [MIT + NO CLAUDE License, MITNC-1.0](LICENSE). The template is from [the-shop/mitnc](https://github.com/the-shop/mitnc/blob/5230ebdd3ca877695d18482a0c079fd1074df595/LICENSE). The project uses the identifier `LicenseRef-MITNC-1.0`. The exclusion in Section 2 applies to the original work. It does not change the licenses of the third-party components below.

## Offline sky data

The two binary catalogs in `shared/src/main/resources/catalog/` are adaptations distributed separately under the [Creative Commons Attribution-ShareAlike 4.0 International license](notices/CC-BY-SA-4.0.txt) ([online text](https://creativecommons.org/licenses/by-sa/4.0/)). The files are included unchanged as catalog resources in the desktop and Android packages. When redistributing the catalogs or their adaptations, retain credit and follow the applicable share-alike terms.

| File | Source and credit | Changes made by tifisht |
| --- | --- | --- |
| `hyg.bin` | David Nash / Astronexus and contributors, [HYG 4.0](https://github.com/astronexus/HYG-Database/tree/c7f7f883fe678cc7680169a50ccd7dcc49b060ce/hyg/CURRENT), [source notice](notices/HYG-LICENSE.md) | Excluded the Sun, selected stars with magnitude ≤ 12, converted right ascension to degrees, retained coordinates and magnitude as float32. |
| `openngc.bin` | Mattia Verga and contributors, [OpenNGC](https://github.com/mattiaverga/OpenNGC/tree/d839b002484f4de9b3c3ead060df2bf12bc1e072), [source credits](https://github.com/mattiaverga/OpenNGC/blob/d839b002484f4de9b3c3ead060df2bf12bc1e072/README.md#data-sources) | Filtered types and missing dimensions, converted coordinates and axes to degrees, angle to radians, used V magnitude or B as fallback. |

HYG draws on the Hipparcos, Yale Bright Star, and Gliese catalogs. OpenNGC acknowledges contributions from NED, HyperLEDA, SIMBAD, HEASARC and the additional sources named in its [upstream acknowledgments](https://github.com/mattiaverga/OpenNGC/blob/d839b002484f4de9b3c3ead060df2bf12bc1e072/README.md). See `tools/catalogs.py` for pinned input versions, checksums and conversion steps. Neither upstream project endorses this simulator.

## Build and runtime

- Gradle 8.13 wrapper scripts and JAR are from the Gradle project. See the [license](notices/Gradle-LICENSE.txt) and [notices](notices/Gradle-NOTICE.txt).
- [Kotlin](https://github.com/JetBrains/kotlin) and [AndroidX](https://source.android.com/docs/setup/about/licenses) are distributed under their own terms, including [Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0). The desktop distribution includes the Kotlin runtime and JetBrains annotations. Android dependencies include AndroidX and Compose.
- Tests use [JUnit 4](https://github.com/junit-team/junit4) and its upstream dependencies. These are not packaged in the application.
