/*
 * Copyright (C) 2026 Roger MacRae
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.google.jetpackcamera.feature.preview.smart

/**
 * FilmMaster: Sky Guide's stars: bright stars of well-known constellations, J2000 positions
 * (right ascension in hours, declination in degrees). Star positions are public facts; precession
 * since 2000 moves them well under a degree, which the overlay can't show anyway.
 */
internal class SkyStar(val name: String, val raHours: Double, val decDegrees: Double, val named: Boolean)

internal class Constellation(val name: String, val lines: List<Pair<String, String>>)

internal object SkyCatalog {
    private fun s(name: String, ra: Double, dec: Double, named: Boolean = false) =
        SkyStar(name, ra, dec, named)

    val stars: Map<String, SkyStar> = listOf(
        // Orion
        s("Betelgeuse", 5.919, 7.407, true), s("Rigel", 5.242, -8.202, true),
        s("Bellatrix", 5.419, 6.350), s("Saiph", 5.796, -9.670), s("Alnitak", 5.679, -1.943),
        s("Alnilam", 5.604, -1.202), s("Mintaka", 5.533, -0.299), s("Meissa", 5.585, 9.934),
        // Ursa Major (Big Dipper)
        s("Dubhe", 11.062, 61.751), s("Merak", 11.031, 56.382), s("Phecda", 11.897, 53.695),
        s("Megrez", 12.257, 57.033), s("Alioth", 12.900, 55.960), s("Mizar", 13.399, 54.925),
        s("Alkaid", 13.792, 49.313),
        // Ursa Minor (Little Dipper)
        s("Polaris", 2.530, 89.264, true), s("Yildun", 17.537, 86.586),
        s("Eps UMi", 16.766, 82.037), s("Zeta UMi", 15.734, 77.795), s("Eta UMi", 16.292, 75.755),
        s("Pherkad", 15.345, 71.834), s("Kochab", 14.845, 74.156),
        // Cassiopeia
        s("Caph", 0.153, 59.150), s("Schedar", 0.675, 56.537), s("Gamma Cas", 0.945, 60.717),
        s("Ruchbah", 1.430, 60.235), s("Segin", 1.907, 63.670),
        // Cygnus
        s("Deneb", 20.690, 45.280, true), s("Sadr", 20.370, 40.257), s("Gienah", 20.770, 33.970),
        s("Delta Cyg", 19.750, 45.131), s("Albireo", 19.512, 27.960),
        // Lyra
        s("Vega", 18.616, 38.784, true), s("Sheliak", 18.835, 33.363), s("Sulafat", 18.982, 32.690),
        s("Zeta Lyr", 18.746, 37.605),
        // Aquila
        s("Altair", 19.846, 8.868, true), s("Tarazed", 19.771, 10.613), s("Alshain", 19.922, 6.407),
        // Scorpius
        s("Antares", 16.490, -26.432, true), s("Dschubba", 16.006, -22.622),
        s("Acrab", 16.091, -19.806), s("Pi Sco", 15.981, -26.114), s("Tau Sco", 16.598, -28.216),
        s("Eps Sco", 16.836, -34.293), s("Mu Sco", 16.864, -38.047), s("Zeta Sco", 16.910, -42.362),
        s("Eta Sco", 17.203, -43.239), s("Sargas", 17.622, -42.998), s("Kappa Sco", 17.708, -39.030),
        s("Lesath", 17.513, -37.296), s("Shaula", 17.560, -37.104),
        // Sagittarius (Teapot)
        s("Kaus Australis", 18.403, -34.385), s("Nunki", 18.921, -26.297),
        s("Ascella", 19.044, -29.880), s("Kaus Media", 18.350, -29.828),
        s("Kaus Borealis", 18.466, -25.422), s("Alnasl", 18.097, -30.424),
        s("Tau Sgr", 19.116, -27.671), s("Phi Sgr", 18.761, -26.991),
        // Leo
        s("Regulus", 10.140, 11.967, true), s("Denebola", 11.818, 14.572), s("Algieba", 10.333, 19.842),
        s("Zosma", 11.235, 20.524), s("Chertan", 11.237, 15.430), s("Eta Leo", 10.122, 16.763),
        s("Adhafera", 10.278, 23.417), s("Rasalas", 9.879, 26.007), s("Eps Leo", 9.764, 23.774),
        // Gemini
        s("Castor", 7.577, 31.888, true), s("Pollux", 7.755, 28.026, true), s("Alhena", 6.629, 16.399),
        s("Mebsuta", 6.732, 25.131), s("Wasat", 7.335, 21.982), s("Tejat", 6.383, 22.514),
        // Taurus
        s("Aldebaran", 4.599, 16.509, true), s("Elnath", 5.438, 28.608), s("Zeta Tau", 5.627, 21.143),
        s("Ain", 4.477, 19.180), s("Gamma Tau", 4.330, 15.628), s("Pleiades", 3.791, 24.105, true),
        // Canis Major and Minor
        s("Sirius", 6.752, -16.716, true), s("Mirzam", 6.378, -17.956), s("Adhara", 6.977, -28.972),
        s("Wezen", 7.140, -26.393), s("Aludra", 7.402, -29.303),
        s("Procyon", 7.655, 5.225, true), s("Gomeisa", 7.453, 8.289),
        // Auriga
        s("Capella", 5.278, 45.998, true), s("Menkalinan", 5.992, 44.948),
        s("Theta Aur", 5.995, 37.213), s("Hassaleh", 4.950, 33.166),
        // Bootes
        s("Arcturus", 14.261, 19.182, true), s("Izar", 14.750, 27.074), s("Muphrid", 13.911, 18.398),
        s("Seginus", 14.535, 38.308), s("Nekkar", 15.032, 40.390), s("Delta Boo", 15.258, 33.315),
        // Pegasus and Andromeda
        s("Markab", 23.079, 15.205), s("Scheat", 23.063, 28.083), s("Algenib", 0.220, 15.184),
        s("Alpheratz", 0.140, 29.091), s("Mirach", 1.162, 35.621), s("Almach", 2.065, 42.330),
        // Perseus
        s("Mirfak", 3.405, 49.861), s("Algol", 3.136, 40.956),
        // Southern sky
        s("Acrux", 12.443, -63.099), s("Mimosa", 12.795, -59.689), s("Gacrux", 12.519, -57.113),
        s("Delta Cru", 12.252, -58.749), s("Rigil Kentaurus", 14.660, -60.835, true),
        s("Hadar", 14.064, -60.373), s("Canopus", 6.399, -52.696, true),
        s("Achernar", 1.629, -57.237, true), s("Fomalhaut", 22.961, -29.622, true),
        // Lone bright stars
        s("Spica", 13.420, -11.161, true), s("Alphecca", 15.578, 26.715)
    ).associateBy { it.name }

    val constellations: List<Constellation> = listOf(
        Constellation(
            "Orion",
            listOf(
                "Meissa" to "Betelgeuse", "Meissa" to "Bellatrix", "Betelgeuse" to "Alnitak",
                "Bellatrix" to "Mintaka", "Mintaka" to "Alnilam", "Alnilam" to "Alnitak",
                "Alnitak" to "Saiph", "Mintaka" to "Rigel"
            )
        ),
        Constellation(
            "Big Dipper",
            listOf(
                "Dubhe" to "Merak", "Merak" to "Phecda", "Phecda" to "Megrez", "Megrez" to "Dubhe",
                "Megrez" to "Alioth", "Alioth" to "Mizar", "Mizar" to "Alkaid"
            )
        ),
        Constellation(
            "Little Dipper",
            listOf(
                "Polaris" to "Yildun", "Yildun" to "Eps UMi", "Eps UMi" to "Zeta UMi",
                "Zeta UMi" to "Kochab", "Kochab" to "Pherkad", "Pherkad" to "Eta UMi",
                "Eta UMi" to "Zeta UMi"
            )
        ),
        Constellation(
            "Cassiopeia",
            listOf(
                "Caph" to "Schedar", "Schedar" to "Gamma Cas", "Gamma Cas" to "Ruchbah",
                "Ruchbah" to "Segin"
            )
        ),
        Constellation(
            "Cygnus",
            listOf(
                "Deneb" to "Sadr", "Sadr" to "Albireo", "Delta Cyg" to "Sadr", "Sadr" to "Gienah"
            )
        ),
        Constellation(
            "Lyra",
            listOf(
                "Vega" to "Zeta Lyr", "Zeta Lyr" to "Sheliak", "Sheliak" to "Sulafat",
                "Sulafat" to "Zeta Lyr"
            )
        ),
        Constellation("Aquila", listOf("Tarazed" to "Altair", "Altair" to "Alshain")),
        Constellation(
            "Scorpius",
            listOf(
                "Acrab" to "Dschubba", "Dschubba" to "Pi Sco", "Dschubba" to "Antares",
                "Antares" to "Tau Sco", "Tau Sco" to "Eps Sco", "Eps Sco" to "Mu Sco",
                "Mu Sco" to "Zeta Sco", "Zeta Sco" to "Eta Sco", "Eta Sco" to "Sargas",
                "Sargas" to "Kappa Sco", "Kappa Sco" to "Lesath", "Lesath" to "Shaula"
            )
        ),
        Constellation(
            "Sagittarius",
            listOf(
                "Alnasl" to "Kaus Media", "Kaus Media" to "Kaus Borealis",
                "Kaus Borealis" to "Phi Sgr", "Phi Sgr" to "Nunki", "Nunki" to "Tau Sgr",
                "Tau Sgr" to "Ascella", "Ascella" to "Kaus Australis",
                "Kaus Australis" to "Alnasl", "Kaus Media" to "Phi Sgr",
                "Ascella" to "Phi Sgr", "Kaus Media" to "Kaus Australis"
            )
        ),
        Constellation(
            "Leo",
            listOf(
                "Regulus" to "Eta Leo", "Eta Leo" to "Algieba", "Algieba" to "Adhafera",
                "Adhafera" to "Rasalas", "Rasalas" to "Eps Leo", "Algieba" to "Zosma",
                "Zosma" to "Denebola", "Denebola" to "Chertan", "Chertan" to "Regulus",
                "Zosma" to "Chertan"
            )
        ),
        Constellation(
            "Gemini",
            listOf(
                "Castor" to "Pollux", "Castor" to "Mebsuta", "Mebsuta" to "Tejat",
                "Pollux" to "Wasat", "Wasat" to "Alhena"
            )
        ),
        Constellation(
            "Taurus",
            listOf(
                "Gamma Tau" to "Aldebaran", "Aldebaran" to "Zeta Tau", "Gamma Tau" to "Ain",
                "Ain" to "Elnath"
            )
        ),
        Constellation(
            "Canis Major",
            listOf(
                "Sirius" to "Mirzam", "Sirius" to "Wezen", "Wezen" to "Adhara", "Wezen" to "Aludra"
            )
        ),
        Constellation("Canis Minor", listOf("Procyon" to "Gomeisa")),
        Constellation(
            "Auriga",
            listOf(
                "Capella" to "Menkalinan", "Menkalinan" to "Theta Aur", "Theta Aur" to "Elnath",
                "Elnath" to "Hassaleh", "Hassaleh" to "Capella"
            )
        ),
        Constellation(
            "Bootes",
            listOf(
                "Arcturus" to "Izar", "Izar" to "Delta Boo", "Delta Boo" to "Nekkar",
                "Nekkar" to "Seginus", "Seginus" to "Arcturus", "Arcturus" to "Muphrid"
            )
        ),
        Constellation(
            "Pegasus",
            listOf(
                "Markab" to "Scheat", "Scheat" to "Alpheratz", "Alpheratz" to "Algenib",
                "Algenib" to "Markab"
            )
        ),
        Constellation("Andromeda", listOf("Alpheratz" to "Mirach", "Mirach" to "Almach")),
        Constellation("Perseus", listOf("Mirfak" to "Algol")),
        Constellation(
            "Southern Cross",
            listOf("Acrux" to "Gacrux", "Mimosa" to "Delta Cru")
        ),
        Constellation("Centaurus", listOf("Rigil Kentaurus" to "Hadar"))
    )
}
