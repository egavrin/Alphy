# Photo card of web photos (in Alpha 38)

## Intent and decisions

The owner saw a web photo of a wombat in the Exa probe of 2026-12-01. He asked for several photos with a swipe to the left and right, and dots under them that show that more photos exist.

Decisions of the owner (2026-12-01):

- A photo card of the host with up to 8 photos from commons.wikimedia.org, pexels.com, pixabay.com, and unsplash.com («ок»).
- The screen never waits for the photos. It shows at once, and the card fills when the photos arrive («ок» to «screen first, photos later»).
- The target pictures in `evidence/carousel-target-2026-12-01/` (light, dark, open fold) are the look («Looks right»).

Implementation choices that the owner saw with the target:

- The card is square on a phone, and 4:3 with a width of at most 500 dp on an open fold.
- The site name sits in a dark pill on the bottom left of each photo. The burned strip under the photo goes.
- Before the photos arrive, the card shows «Ищу фото…» on the stage color.
- A screen with a large picture of the base gets no card, as before (`LibrarySearch.hasPicture`).
- A screen whose large picture the model drew gets the photo card above that picture. The drawn picture stays.
  - Changed by the owner on 2026-12-01 («Зачем нам под фотографией из интернета сгенерированное изображение? Кажется, это дубликация»): the photos take the place of a plain drawn picture. A drawing with controls, a play row, or a task keeps its place, with the card under the title.
  - Then («зачем рисовать? Просто подождем, пока картинка придет»): the card waits with «Ищу фото…» in the place of the plain picture, and the drawing shows only when no photo comes.
  - Then (photo skip, «Рисованные изображения нужно пропускать, когда мы картинку ожидаем. Бэкап в виде картинки не нужен»): photos show only on a screen about how a thing looks. With the grant of the host (search on, a saved Exa key, and no base picture in the request), the template call offers the template `photos`, which draws nothing. The model chooses it for a request about appearance, and a drawn template for each other request. Only a screen of the template `photos` shows the card, in the place of the picture. A drawn screen shows no card, and its photos give no stored set and no chip. With no photo, the screen of photos shows its title and its caption. The chat card and the app pane show the stored set of a screen of photos.

  - Then (Alpha 39, the owner's choice of faults 2 and 3 on 2026-12-02): the Exa search starts only when the screen is a screen of photos (the first line of its template call on the stage, or its stored screen), so a why or how screen sends nothing to Exa. Then (the owner's phone, Alpha 39): the template photos gives its frame at its first line, so the search starts at the first line of the template call, and the search keeps 16 candidates and downloads until 8 photos are good. With search on and an Exa key, the routing call of a spoken request sends a request to see a real thing, such as «Покажи вомбата», to a screen and not to a generated image, and the template line «Web photos» names that request too.

Base: commit 28ca4145 (Exa search, `webPicturesOn = false`, `WebPictures`, `ExaSearch.pictures`, `smallerPicture`).

## Requirements

R1. Start and no wait:
  - A spoken screen request with search on, an Exa key, and no base picture starts the picture call beside the routing call, as in Alpha 38.
  - No call of the screen waits for the photos. The template call and the early plan start at the Alpha 38 time.
  - The photos do not go into the model prompts. The card is a part of the host, so `candidates()` and the burned site strip of `WebPictures` go.
  - `webPicturesOn` goes.

R2. The card:
  - The card is drawn by the stage (`DialogueStage.kt`) under the title of the screen, from the moment that the screen shows.
  - It shows «Ищу фото…» until the photos arrive. It shows the photos when the first one is decoded, and it adds later ones as they arrive. Up to 8 photos.
  - A pager with a swipe left and right shows one photo at a time. Dots under the photo show the count and the current photo. The active dot is a 20 × 7 dp accent bar, and each other dot is a 7 dp circle.
  - Each photo has a pill with a link glyph and its site name. A tap on the pill opens the page of the photo. A tap on the photo does nothing.
  - TalkBack reads each photo as «Фото N из M, <site>» and the pager as a list.
  - If the picture call fails, or no photo arrives within 8 s of its start, the card goes and the screen keeps its layout with no gap.
R3. Sources and storage:
  - Each shown photo is a source chip of the reply with its page, as in Alpha 38.
  - A reopened screen shows the stored photos of its request at once.
  - Stored photos of a screen that the person deletes are deleted with it.
  - The folder keeps at most 200 photo sets. The oldest set goes first.
R4. Privacy: a message with search off sends nothing to Exa, as in Alpha 38.

## Tests

- Device test, no wait: a fake picture source answers after 5 s, and the routing answers after 3 s. The template call starts within 300 ms of `early_plan_start`, as `webPhotosNeverDelayTheTemplateCall` checks now.
- Device test, late fill: a fake source gives 5 photos after 2 s.
  - The screen shows before the photos with «Ищу фото…».
  - The card then has 5 dots. A swipe moves the active dot to 2.
  - A tap on the site pill opens the page URL.
- Device tests, failures: one test for no photo within 8 s and one for a failed call. In both, the card goes, and nothing else on the screen moves.
- Device test: with search off, no picture call goes out.
- Device test: a reopened screen shows its stored photos with no network.
- Device test: storage keeps at most 200 sets, and a deleted screen deletes its set.
- Pictures (look gate): the states of the target, light and dark, at phone width (411 dp) and on an open fold. Compare them with `evidence/carousel-target-2026-12-01/` before the release.
- Paid check (at most 30 chat calls and 30 Exa calls): 6 spoken questions «Как выглядит …?»: a wombat, the Eiffel Tower, a cheetah, a koala, a lighthouse, a volcano.
  - Record the time from the screen to its first photo.
  - Count the questions that show at least 2 photos.
  - Look at each picture.
