# ORBIS — simulateur gravitationnel à N corps

Bac à sable cosmique pour Android, en temps réel à 120 images/s. Lance des planètes,
des étoiles et des trous noirs du bout du doigt, regarde-les orbiter, fusionner,
s'effondrer en supernova — ou fais se percuter deux galaxies de 2 600 étoiles chacune.

| Collision galactique | Ballet à trois | Système solaire | Étoile binaire |
|---|---|---|---|
| ![](docs/collision.jpg) | ![](docs/huit.jpg) | ![](docs/solaire.jpg) | ![](docs/binaire.jpg) |

## Gestes

| Geste | Effet |
|---|---|
| **Taper** dans le vide | crée l'astre choisi, directement **en orbite circulaire** autour de l'astre dominant |
| **Glisser** (lance-pierre) | tire l'astre ; la **trajectoire prévue** s'affiche en pointillés, avec le point d'impact |
| **2 doigts** | zoom et déplacement (désactive la caméra auto) |
| **Taper un astre** | le scanne (masse, vitesse, rayon) et la caméra le suit — même après une fusion |
| Outil **NUAGE** + glisser | pulvérise des poussières en orbite (on « peint » des anneaux) |

## Ce qu'il y a sous le capot

- **Physique** : intégrateur saute-mouton (symplectique, conserve l'énergie sur la durée),
  gravité adoucie, collisions avec **fusion** (quantité de mouvement conservée).
- **Poussières** : jusqu'à 7 000 particules sans masse qui ne ressentent que les 24 corps
  les plus massifs — c'est ce qui permet des galaxies entières sur un téléphone.
- **Supernova** : une étoile qui dépasse 60 000 unités de masse explose ; les débris sont
  éjectés au-delà de la vitesse de libération, un trou noir reste, et le temps passe au
  **ralenti** pendant l'explosion.
- **Grille d'espace-temps** néon qui se creuse autour des masses.
- **Rendu** : halos additifs, aigrettes de diffraction, planètes éclairées du côté de leur
  étoile, anneaux, disque d'accrétion et anneau de photons des trous noirs, traînées
  dégradées, parallaxe du fond selon l'inclinaison du téléphone.
- **Caméra auto** : cadre en continu tout ce qui est encore lié gravitationnellement au
  système (les fugitifs et les débris éjectés sont ignorés).
- **Son 100 % procédural** (aucun fichier audio) : bourdonnement spatial, impacts dont le
  grondement suit l'énergie de la collision, détonation des supernovas.
- **Vibrations** à chaque impact, proportionnelles à leur violence.
- **Capture** en PNG dans *Images/Orbis*, **mode cinéma** sans interface.

## Scénarios

Collision galactique · Galaxie spirale · Système solaire · Étoile binaire ·
Ballet à trois (la chorégraphie en « 8 » de Chenciner–Montgomery) · Effondrement (supernova) ·
Accrétion (240 planétésimaux qui forment des planètes) · Vide.

## Économiseur d'écran

Orbis s'installe aussi comme **économiseur d'écran** Android (rien n'est activé d'office) :
*Réglages › Affichage › Économiseur d'écran › Orbis*. Il enchaîne les scénarios, fait
traverser des intrus de temps en temps et affiche une horloge néon qui dérive lentement
(pour ne pas marquer l'écran).

## Compiler

Kotlin + Jetpack Compose (interface) + `Canvas` Android (rendu), minSdk 29.

```sh
./gradlew assembleDebug      # build de dev (avec DebugKit sur 127.0.0.1:8769)
./gradlew assembleRelease    # build signée si /root/.keys/orbis.properties existe
```

Options de lancement utiles en test :
`am start -n io.github.fredfokan.orbis/.MainActivity --es preset huit --ez muet true` ·
`--ez demo true` (mode économiseur d'écran dans l'appli).
