Make seven weather pictures and six ready screens of the weather for the Alphy content base. The result is one pull request to `main` of this repository.

Follow `content/plan/prompts/fill-3-5-batch-2.md` for the pictures, in each point: what to read first, the entry, the dry run, the paid calls with their counter, the build, the look at each picture on three grounds, the checks, and the limits. Follow `content/plan/prompts/ready-screens-1.md` for the screens. This file gives only the changes.

## The changes

- The branch is `content/weather-1`. One pull request, with one commit for the pictures and one for the screens.
- Start after the merge of the pictures of ages 8 to 10 (`prompts/fill-8-10-pictures.md`). Three weather pictures come with them: the hurricane, the puddle, and the rain gauge.
- The work list is `content/plan/more/weather.json`: `pictures_to_make` (7 pictures) and `ready_screens` (6 screens). `have` lists the weather pictures that are on `main`.
- Each record of a picture gives the id, one line of what it shows, the topics, and the first age. Write the names, the line, and the words in Russian and English by the guide. `ages`: from the first age of the record to 10.
- The hard cap is 10 calls of the image API in all.
- The pull request has the title "Add seven weather pictures and six weather screens".

## The pictures

- Each one is a single thing on a clear ground, in the look of `world.weather.cloud` and `world.weather.rain_cloud`. The seven pictures and the weather pictures of `main` must look like one set, because a week of weather shows them side by side.
- A white or a clear thing needs an edge or a color: the fog, the snow cloud, the frost.
- `world.weather.weather_vane` has no letter and no digit.
- `world.weather.heat_sun` differs clearly from `space.sky.sun` at a small size.

## The screens

- `world.weather.week_pictogram`: the names of the days are words of the block. The say line counts one kind of day, such as the days with sun, and the count is right for the pictures of the screen.
- `world.weather.what_to_wear`: use a child of the base and the clothes of the base. The choice changes the clothes beside the child, and the say line names them.
- `world.weather.storm_safe`: the last step shows a child who goes inside with an adult. The screen gives no step of first aid and no rule past "go inside and stay with an adult".
- `world.weather.rainbow_forms`: the light goes into one drop and leaves as a band of colors. The order of the colors is right: red on the outer side.
- `world.weather.cloud_kinds`: the cloud pictures of `main` and of this stage, each with one true line.
- Each fact comes from a source that you opened. Give the link in `source.link`.
- A screen that its template cannot make stays `planned`, with the fault of the build in the pull request.

## Not in this stage

A card of the present forecast is not in this stage. The app answers the present weather as text today, and a card with real data waits for a decision of the owner.
