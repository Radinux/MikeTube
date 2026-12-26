package app.mikeneko.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import app.mikeneko.R

/** Sur Android, le disque tourne sur le fil du rendu (AnimatedVectorDrawable), qui n'existe pas ici : le chat seul. */
@Composable
internal fun BootVinyl(modifier: Modifier) = Image(painterResource(R.drawable.boot_vinyl_cat), null, modifier)
