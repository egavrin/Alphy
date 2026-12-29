# Content Store check on the phone

Goal: on your phone, confirm that a lesson from the Content Store has speech, pictures, and 3D scenes.

## Before the check

1. Start the store on the Mac so that it accepts connections from the home network, not only from localhost.
2. Find the network address of the Mac, for example `192.168.1.20`. Connect the phone to the same Wi-Fi network.
3. On the phone, open `http://192.168.1.20:4747/` in the browser. Any answer means that the phone can reach the store.
4. In Alphy, open «Настройки» → «Сервис ИИ» → «Хранилище». Type `http://192.168.1.20:4747` in «Адрес хранилища».
5. If the field shows «Адрес не подходит», the address is not a home-network address. Use `https` for any other host.

## What to say and what to see

1. Turn on the voice mode. Say: «Проведи урок по шагам: путь света от Млечного Пути через Солнце до зелёного листа».
2. Expect a picture with its title, and the first words of the voice about 1 s later. The voice tells the first step in the store's own words.
3. Expect a new picture and a new title at each new subject: galaxy, Sun, plant, leaf.
4. At each question of the lesson, say «Не знаю, расскажи дальше». The lesson must continue with the next step.
5. In the middle of a step, ask an unrelated question with the name «Алфи». After the answer, say «Продолжай». The lesson must continue at the same step.
6. When the store holds the app scenes, ask about a subject with a 3D scene, for example «Расскажи про Землю». Expect the scene to turn and a step action to move it.

## Where the record is

Settings → Голос → «Проверка» → «Последний ответ из хранилища» shows these lines:

- The mode («урок»), the subjects, the number of told steps, the views, and the answers.
- «Пакет / Вид / Первое слово»: the time in ms from the end of your phrase.
- «Решение / Маршрут / Пересказ»: the time of each model call.

«Последний проход по шагам» gives the reason that the last walk stopped.

## What each observation means

- No picture and a drawn screen in its place: the pack did not arrive within 1.5 s. Check the address and the Wi-Fi network. «Пакет» is empty.
- A picture and then 5 s or more of silence: speech waited for a call. Send the «Первое слово» and «Решение» numbers.
- The walk stops and the reason is «голос не может сказать текст шага»: a step text is not in Russian. Send the subject name.
- The first two steps of a subject sound like book text, and the later steps sound simpler: this is correct. The retold text arrives after those steps have already gone to the voice.
- The 3D scene is blank, but the steps continue: the WebView of the phone does not draw 3D. Send the phone model. The emulators have the same limit.
- The scene shows, but a step action does not move it: the action does not reach the scene code. Send the step number.
- A question in the lesson opens a different screen in place of the lesson: this is a routing fault. Send the words that you said.
