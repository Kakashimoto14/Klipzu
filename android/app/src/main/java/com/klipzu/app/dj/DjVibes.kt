package com.klipzu.app.dj

/**
 * What people mean by a mood: "sexy dance" is Meet Me Halfway and Careless Whisper, not songs that are called
 * "Sexy Dance". Known without asking anybody, so there are songs at once. Moods it doesn't know are looked up in
 * the playlists others made for them (see [EngineSongs.playlists]). Pure, so it's unit tested.
 */
object DjVibes {
    class Pick(val title: String, val artist: String)

    private class Mood(words: String, songs: String) {
        val words = Regex("\\b($words)", RegexOption.IGNORE_CASE)
        val songs = songs.trim().lines().map { line -> line.trim().split(" | ").let { Pick(it[0], it[1]) } }
    }

    private fun of(wish: String): List<Pick> {
        val fits = moods.filter { it.words.containsMatchIn(wish) }
        if (fits.size < 2) return fits.firstOrNull()?.songs.orEmpty()
        // "90s hip hop": only what is both. Too few of those and the playlists know better.
        fun key(p: Pick) = p.title.lowercase()
        val both = fits.drop(1).fold(fits[0].songs) { left, m -> left.filter { p -> m.songs.any { key(it) == key(p) } } }
        return if (both.size >= 4) both else emptyList()
    }

    private fun isMood(wish: String) = moods.any { it.words.containsMatchIn(wish) }

    private val moods = listOf(
        Mood("sexy|sensual|seductive|macho|twerk|strip|pole ?danc|lap ?dance|giling|naughty|hot danc", """
            Meet Me Halfway | Black Eyed Peas
            Careless Whisper | George Michael
            Pony | Ginuwine
            Buttons | The Pussycat Dolls
            Don't Cha | The Pussycat Dolls
            Earned It | The Weeknd
            Dangerous Woman | Ariana Grande
            Naughty Girl | Beyoncé
            Baby Boy | Beyoncé
            Partition | Beyoncé
            Promiscuous | Nelly Furtado
            Say It Right | Nelly Furtado
            SexyBack | Justin Timberlake
            Candy Shop | 50 Cent
            My Boo | Usher
            Yeah! | Usher
            Body Party | Ciara
            Goodies | Ciara
            1, 2 Step | Ciara
            Rude Boy | Rihanna
            Skin | Rihanna
            Whine Up | Kat DeLuna
            Hips Don't Lie | Shakira
            Gasolina | Daddy Yankee
            Temperature | Sean Paul
            Get Busy | Sean Paul
            Low | Flo Rida
            Birthday Sex | Jeremih
            Dilemma | Nelly
            Hot in Herre | Nelly
        """),
        Mood("hip[- ]?hop|rap\\b|rapper|gangsta", """
            In Da Club | 50 Cent
            Still D.R.E. | Dr. Dre
            The Next Episode | Dr. Dre
            Lose Yourself | Eminem
            Without Me | Eminem
            HUMBLE. | Kendrick Lamar
            Not Like Us | Kendrick Lamar
            SICKO MODE | Travis Scott
            goosebumps | Travis Scott
            God's Plan | Drake
            Hotline Bling | Drake
            Gold Digger | Kanye West
            Stronger | Kanye West
            Empire State of Mind | JAY-Z
            Hypnotize | The Notorious B.I.G.
            Juicy | The Notorious B.I.G.
            California Love | 2Pac
            Drop It Like It's Hot | Snoop Dogg
            Gin and Juice | Snoop Dogg
            Hot in Herre | Nelly
            Ride Wit Me | Nelly
            Yeah! | Usher
            Get Low | Lil Jon & The East Side Boyz
            Candy Shop | 50 Cent
            Black and Yellow | Wiz Khalifa
            Congratulations | Post Malone
            rockstar | Post Malone
            No Role Modelz | J. Cole
            Bodak Yellow | Cardi B
            Super Bass | Nicki Minaj
        """),
        Mood("r ?& ?b\\b|rnb\\b|r and b|slow ?jam|soul\\b", """
            No Scrubs | TLC
            Say My Name | Destiny's Child
            U Remind Me | Usher
            U Got It Bad | Usher
            My Boo | Usher
            Burn | Usher
            So Sick | Ne-Yo
            Because of You | Ne-Yo
            Miss Independent | Ne-Yo
            We Belong Together | Mariah Carey
            Always Be My Baby | Mariah Carey
            Let Me Love You | Mario
            If I Ain't Got You | Alicia Keys
            No One | Alicia Keys
            Fallin' | Alicia Keys
            Weak | SWV
            Right Here | SWV
            End of the Road | Boyz II Men
            On Bended Knee | Boyz II Men
            I'll Make Love to You | Boyz II Men
            Best Part | Daniel Caesar
            Get You | Daniel Caesar
            Kill Bill | SZA
            Snooze | SZA
            Good Days | SZA
            Pony | Ginuwine
            Differences | Ginuwine
            Leave the Door Open | Silk Sonic
            Die For You | The Weeknd
            Out of Time | The Weeknd
            Creep | TLC
            Waterfalls | TLC
            Dilemma | Nelly
            Confessions Part II | Usher
            Foolish | Ashanti
            Return of the Mack | Mark Morrison
            No Diggity | Blackstreet
            Adorn | Miguel
            Sure Thing | Miguel
            Thinkin Bout You | Frank Ocean
            Come Through | H.E.R.
            Higa | Arthur Nery
            Pagsamo | Arthur Nery
            Binibini | Zack Tabudlo
        """),
        Mood("fiesta|pinoy (party|dance|disco)|sayaw|barangay|pista\\b|novelty", """
            Otso Otso | Bayani Agbayani
            Spaghetti Song | SexBomb Girls
            Bakit Papa | SexBomb Girls
            Boom Tarat Tarat | Willie Revillame
            Ispageting Pababa | SexBomb Girls
            Totoy Bibo | Vhong Navarro
            Mr. Suave | Parokya ni Edgar
            Chicken Adobo | Skusta Clee
            Zebbiana | Skusta Clee
            Pantropiko | BINI
            Gento | SB19
            Dam | SB19
            Hayaan Mo Sila | Ex Battalion
            Humanap Ka ng Panget | Andrew E.
            Ang Kawawang Cowboy | Fred Panopio
            Annie Batungbakal | Hotdog
            Katawan | Hagibis
            Boom Panes | Vice Ganda
            Doo Bidoo | Apo Hiking Society
            Manila | Hotdog
        """),
        Mood("opm|pinoy|filipino|tagalog|philippine", """
            Pantropiko | BINI
            Salamin, Salamin | BINI
            Karera | BINI
            Gento | SB19
            MAPA | SB19
            Tadhana | Up Dharma Down
            Ang Huling El Bimbo | Eraserheads
            With a Smile | Eraserheads
            Harana | Parokya ni Edgar
            Halaga | Parokya ni Edgar
            Narda | Kamikazee
            Jopay | Mayonnaise
            Hawak Kamay | Yeng Constantino
            Ikaw | Yeng Constantino
            Kathang Isip | Ben&Ben
            Leaves | Ben&Ben
            Buwan | Juan Karlos
            ERE | Juan Karlos
            Raining in Manila | Lola Amour
            Paubaya | Moira Dela Torre
            Mundo | IV of Spades
            Multo | Cup of Joe
            Tingin | Cup of Joe
            Sining | Dionela
            Palagi | TJ Monterde
            Magbalik | Callalily
            Kahit Maputi Na ang Buhok Ko | Moira Dela Torre
            Kung 'Di Rin Lang Ikaw | December Avenue
            Upuan | Gloc-9
            Hayaan Mo Sila | Ex Battalion
        """),
        Mood("disco|70s|70'?s|seventies|funk\\b", """
            Stayin' Alive | Bee Gees
            Night Fever | Bee Gees
            You Should Be Dancing | Bee Gees
            Dancing Queen | ABBA
            Gimme! Gimme! Gimme! | ABBA
            I Will Survive | Gloria Gaynor
            Le Freak | Chic
            Good Times | Chic
            September | Earth, Wind & Fire
            Boogie Wonderland | Earth, Wind & Fire
            Don't Stop 'Til You Get Enough | Michael Jackson
            Y.M.C.A. | Village People
            Hot Stuff | Donna Summer
            I Feel Love | Donna Summer
            Daddy Cool | Boney M.
            Rasputin | Boney M.
            Funkytown | Lipps Inc.
            Born to Be Alive | Patrick Hernandez
            We Are Family | Sister Sledge
            Play That Funky Music | Wild Cherry
            Celebration | Kool & The Gang
            Ring My Bell | Anita Ward
        """),
        Mood("80s|80'?s|eighties|new wave", """
            Billie Jean | Michael Jackson
            Beat It | Michael Jackson
            Take On Me | a-ha
            Girls Just Want to Have Fun | Cyndi Lauper
            I Wanna Dance with Somebody | Whitney Houston
            Never Gonna Give You Up | Rick Astley
            Together Forever | Rick Astley
            Like a Virgin | Madonna
            Into the Groove | Madonna
            Wake Me Up Before You Go-Go | Wham!
            Careless Whisper | George Michael
            Blue Monday | New Order
            Bizarre Love Triangle | New Order
            Just Can't Get Enough | Depeche Mode
            You Spin Me Round (Like a Record) | Dead Or Alive
            Sweet Dreams (Are Made of This) | Eurythmics
            Livin' on a Prayer | Bon Jovi
            Don't You (Forget About Me) | Simple Minds
            Tainted Love | Soft Cell
            Forever Young | Alphaville
            Big in Japan | Alphaville
            Footloose | Kenny Loggins
            Maniac | Michael Sembello
            Everybody Wants to Rule the World | Tears for Fears
        """),
        Mood("90s|90'?s|nineties|eurodance", """
            Rhythm Is a Dancer | Snap!
            What Is Love | Haddaway
            Mr. Vain | Culture Beat
            Be My Lover | La Bouche
            Another Night | Real McCoy
            Blue (Da Ba Dee) | Eiffel 65
            Barbie Girl | Aqua
            Everybody (Backstreet's Back) | Backstreet Boys
            I Want It That Way | Backstreet Boys
            Wannabe | Spice Girls
            ...Baby One More Time | Britney Spears
            No Scrubs | TLC
            Creep | TLC
            Pony | Ginuwine
            California Love | 2Pac
            Hypnotize | The Notorious B.I.G.
            Juicy | The Notorious B.I.G.
            The Next Episode | Dr. Dre
            Still D.R.E. | Dr. Dre
            Gin and Juice | Snoop Dogg
            Macarena | Los Del Rio
            U Can't Touch This | MC Hammer
            Ice Ice Baby | Vanilla Ice
            Believe | Cher
            End of the Road | Boyz II Men
            Smells Like Teen Spirit | Nirvana
            Wonderwall | Oasis
            Zombie | The Cranberries
            Ang Huling El Bimbo | Eraserheads
            With a Smile | Eraserheads
        """),
        Mood("2000s|2000'?s|y2k|throwback|old ?school|early 2000|nostalgi|batang 90", """
            Yeah! | Usher
            In Da Club | 50 Cent
            Hips Don't Lie | Shakira
            Crazy in Love | Beyoncé
            Low | Flo Rida
            Right Round | Flo Rida
            Umbrella | Rihanna
            Don't Stop the Music | Rihanna
            I Gotta Feeling | Black Eyed Peas
            Boom Boom Pow | Black Eyed Peas
            Meet Me Halfway | Black Eyed Peas
            Toxic | Britney Spears
            Gimme More | Britney Spears
            Poker Face | Lady Gaga
            Just Dance | Lady Gaga
            Hot N Cold | Katy Perry
            Temperature | Sean Paul
            Get Busy | Sean Paul
            Hey Ya! | OutKast
            Ms. Jackson | OutKast
            SexyBack | Justin Timberlake
            Promiscuous | Nelly Furtado
            Maneater | Nelly Furtado
            Beautiful Girls | Sean Kingston
            Smack That | Akon
            Don't Matter | Akon
            Get Low | Lil Jon & The East Side Boyz
            Hot in Herre | Nelly
            So Sick | Ne-Yo
            Stronger | Kanye West
        """),
        Mood("edm|festival|rave|electro|big room|club\\b|clubbing|tomorrowland", """
            Titanium | David Guetta
            Levels | Avicii
            Wake Me Up | Avicii
            The Nights | Avicii
            Animals | Martin Garrix
            Scared to Be Lonely | Martin Garrix
            Don't You Worry Child | Swedish House Mafia
            Clarity | Zedd
            Stay the Night | Zedd
            Lean On | Major Lazer
            Turn Down for What | DJ Snake
            Taki Taki | DJ Snake
            Let Me Love You | DJ Snake
            Tremor | Dimitri Vegas & Like Mike
            Tsunami | DVBBS
            This Is What You Came For | Calvin Harris
            Summer | Calvin Harris
            Feel So Close | Calvin Harris
            Closer | The Chainsmokers
            Alone | Marshmello
            Happier | Marshmello
            Faded | Alan Walker
            Sandstorm | Darude
            One More Time | Daft Punk
            I'm Good (Blue) | David Guetta
            The Business | Tiësto
        """),
        Mood("house\\b|deep house|tech house|techno|garage", """
            One More Time | Daft Punk
            Music Sounds Better with You | Stardust
            Show Me Love | Robin S.
            Gypsy Woman (She's Homeless) | Crystal Waters
            Finally | CeCe Peniston
            Around the World | Daft Punk
            Losing It | FISHER
            Latch | Disclosure
            White Noise | Disclosure
            Cola | CamelPhat
            Pjanoo | Eric Prydz
            Call on Me | Eric Prydz
            Satisfaction | Benny Benassi
            Lola's Theme | The Shapeshifters
            World Hold On | Bob Sinclar
            Love Generation | Bob Sinclar
            Lady (Hear Me Tonight) | Modjo
            Where Them Girls At | David Guetta
            Prayer in C | Lilly Wood & The Prick
            Waves | Mr. Probz
            Piece of Your Heart | MEDUZA
            Head & Heart | Joel Corry
            Rumble | Skrillex
        """),
        Mood("reggaet|latin|salsa|spanish|perreo|bachata|havana", """
            Despacito | Luis Fonsi
            Gasolina | Daddy Yankee
            Con Calma | Daddy Yankee
            Dura | Daddy Yankee
            Mi Gente | J Balvin
            Taki Taki | DJ Snake
            Bailando | Enrique Iglesias
            Danza Kuduro | Don Omar
            Tití Me Preguntó | Bad Bunny
            Dákiti | Bad Bunny
            DtMF | Bad Bunny
            Hawái | Maluma
            Felices los 4 | Maluma
            Waka Waka (This Time for Africa) | Shakira
            Hips Don't Lie | Shakira
            La Bicicleta | Carlos Vives
            Échame La Culpa | Luis Fonsi
            Pepas | Farruko
            TQG | KAROL G
            Tusa | KAROL G
            Propuesta Indecente | Romeo Santos
            Obsesión | Aventura
            Havana | Camila Cabello
        """),
        Mood("reggae(?!t)|dancehall|island|jamaica|rasta|beach", """
            Is This Love | Bob Marley & The Wailers
            Three Little Birds | Bob Marley & The Wailers
            Could You Be Loved | Bob Marley & The Wailers
            Red Red Wine | UB40
            Kingston Town | UB40
            Can't Help Falling in Love | UB40
            It Wasn't Me | Shaggy
            Angel | Shaggy
            Boombastic | Shaggy
            Temperature | Sean Paul
            Get Busy | Sean Paul
            Cheerleader | OMI
            Rude | MAGIC!
            Sweat (A La La La La Long) | Inner Circle
            Bad Boys | Inner Circle
            Welcome to Jamrock | Damian Marley
            Tulog Na | Sugarfree
            Tide Is High | Blondie
            Here Comes the Hotstepper | Ini Kamoze
            Everything I Own | Ken Boothe
            Many Rivers to Cross | Jimmy Cliff
        """),
        Mood("rock\\b|metal\\b|punk|grunge|emo\\b|banda", """
            Smells Like Teen Spirit | Nirvana
            Numb | Linkin Park
            In the End | Linkin Park
            Mr. Brightside | The Killers
            Welcome to the Black Parade | My Chemical Romance
            I'm Not Okay (I Promise) | My Chemical Romance
            Basket Case | Green Day
            Boulevard of Broken Dreams | Green Day
            All the Small Things | blink-182
            Misery Business | Paramore
            Sugar, We're Goin Down | Fall Out Boy
            Livin' on a Prayer | Bon Jovi
            Sweet Child O' Mine | Guns N' Roses
            Back in Black | AC/DC
            Thunderstruck | AC/DC
            Enter Sandman | Metallica
            Don't Stop Believin' | Journey
            Bohemian Rhapsody | Queen
            We Will Rock You | Queen
            Zombie | The Cranberries
            Narda | Kamikazee
            Jopay | Mayonnaise
            Halaga | Parokya ni Edgar
            Ang Huling El Bimbo | Eraserheads
            Seven Nation Army | The White Stripes
        """),
        Mood("k-?pop|korean|bts\\b|blackpink", """
            Dynamite | BTS
            Butter | BTS
            Boy With Luv | BTS
            DDU-DU DDU-DU | BLACKPINK
            How You Like That | BLACKPINK
            Kill This Love | BLACKPINK
            Gangnam Style | PSY
            Super Shy | NewJeans
            Hype Boy | NewJeans
            Ditto | NewJeans
            What Is Love? | TWICE
            FANCY | TWICE
            Cheer Up | TWICE
            Supernova | aespa
            Next Level | aespa
            LOVE DIVE | IVE
            ANTIFRAGILE | LE SSERAFIM
            God's Menu | Stray Kids
            Bang Bang Bang | BIGBANG
            Fantastic Baby | BIGBANG
            Gee | Girls' Generation
            Sorry, Sorry | Super Junior
            APT. | ROSÉ
            Growl | EXO
            Queencard | (G)I-DLE
        """),
        Mood("love|romantic|romance|wedding|kasal|harana|valentine|kilig|date night|anniversar", """
            Perfect | Ed Sheeran
            Thinking Out Loud | Ed Sheeran
            All of Me | John Legend
            A Thousand Years | Christina Perri
            Just the Way You Are | Bruno Mars
            Marry You | Bruno Mars
            Can't Help Falling in Love | Elvis Presley
            I Don't Want to Miss a Thing | Aerosmith
            Because You Loved Me | Céline Dion
            Best Part | Daniel Caesar
            Lover | Taylor Swift
            Endless Love | Lionel Richie
            Nothing's Gonna Change My Love for You | George Benson
            Make You Feel My Love | Adele
            Until I Found You | Stephen Sanchez
            Die With A Smile | Lady Gaga
            Harana | Parokya ni Edgar
            Ikaw | Yeng Constantino
            Tadhana | Up Dharma Down
            Leaves | Ben&Ben
            Palagi | TJ Monterde
            Sining | Dionela
            Tingin | Cup of Joe
            With a Smile | Eraserheads
        """),
        Mood("sad\\b|heart ?br|hugot|senti|cry|break ?up|broken|lonely|move on|malungkot", """
            Someone Like You | Adele
            When I Was Your Man | Bruno Mars
            Someone You Loved | Lewis Capaldi
            Let Her Go | Passenger
            Fix You | Coldplay
            Say Something | A Great Big World
            Too Good at Goodbyes | Sam Smith
            drivers license | Olivia Rodrigo
            All Too Well | Taylor Swift
            Jar of Hearts | Christina Perri
            Stay | Rihanna
            The Night We Met | Lord Huron
            Glimpse of Us | Joji
            Happier | Ed Sheeran
            Paubaya | Moira Dela Torre
            Kathang Isip | Ben&Ben
            Kung 'Di Rin Lang Ikaw | December Avenue
            Multo | Cup of Joe
            Tadhana | Up Dharma Down
            ERE | Juan Karlos
            Magbalik | Callalily
            Before You Go | Lewis Capaldi
        """),
        Mood("chill|relax|study|lo-?fi|coffee|cafe|calm|sleep|rainy|acoustic", """
            Sunflower | Post Malone
            Location | Khalid
            Better | Khalid
            Best Part | Daniel Caesar
            Put Your Records On | Corinne Bailey Rae
            Banana Pancakes | Jack Johnson
            Better Together | Jack Johnson
            I'm Yours | Jason Mraz
            Lucky | Jason Mraz
            Ocean Eyes | Billie Eilish
            Yellow | Coldplay
            Sparks | Coldplay
            Gravity | John Mayer
            Daylight | David Kushner
            Heather | Conan Gray
            Coffee | beabadoobee
            Glue Song | beabadoobee
            Slow Dancing in the Dark | Joji
            Apocalypse | Cigarettes After Sex
            Redbone | Childish Gambino
            Leaves | Ben&Ben
            Say You Won't Let Go | James Arthur
        """),
        Mood("work ?out|gym|exercise|running|jogging|cardio|motivat|pump|hype", """
            Eye of the Tiger | Survivor
            Till I Collapse | Eminem
            Lose Yourself | Eminem
            Stronger | Kanye West
            POWER | Kanye West
            Can't Hold Us | Macklemore & Ryan Lewis
            Believer | Imagine Dragons
            Thunder | Imagine Dragons
            Turn Down for What | DJ Snake
            Titanium | David Guetta
            Animals | Martin Garrix
            Pump It | Black Eyed Peas
            HUMBLE. | Kendrick Lamar
            SICKO MODE | Travis Scott
            Physical | Dua Lipa
            Don't Start Now | Dua Lipa
            Uptown Funk | Mark Ronson
            Work B**ch | Britney Spears
            We Will Rock You | Queen
            Thunderstruck | AC/DC
            Remember the Name | Fort Minor
            Numb/Encore | JAY-Z & Linkin Park
        """),
        Mood("christmas|xmas|pasko|holiday|noche buena", """
            All I Want for Christmas Is You | Mariah Carey
            Last Christmas | Wham!
            Jingle Bell Rock | Bobby Helms
            Rockin' Around the Christmas Tree | Brenda Lee
            Feliz Navidad | José Feliciano
            Christmas in Our Hearts | Jose Mari Chan
            A Perfect Christmas | Jose Mari Chan
            Santa Tell Me | Ariana Grande
            It's Beginning to Look a Lot Like Christmas | Michael Bublé
            Mistletoe | Justin Bieber
            Underneath the Tree | Kelly Clarkson
            Kumukutikutitap | Ryan Cayabyab
            Star ng Pasko | ABS-CBN Music All-Stars
            Christmas Won't Be the Same Without You | Martin Nievera
            Pasko Na Naman | Apo Hiking Society
            Merry Christmas Everyone | Shakin' Stevens
            Do They Know It's Christmas? | Band Aid
            Let It Snow! Let It Snow! Let It Snow! | Dean Martin
            Snowman | Sia
        """),
        Mood("happy|feel ?good|road ?trip|summer|good vibes|travel|masaya|outing|picnic", """
            Happy | Pharrell Williams
            Can't Stop the Feeling! | Justin Timberlake
            Uptown Funk | Mark Ronson
            Shut Up and Dance | WALK THE MOON
            Good Time | Owl City
            Best Day of My Life | American Authors
            On Top of the World | Imagine Dragons
            Walking on Sunshine | Katrina & The Waves
            Cheerleader | OMI
            Sugar | Maroon 5
            Counting Stars | OneRepublic
            Riptide | Vance Joy
            Ho Hey | The Lumineers
            Budapest | George Ezra
            Shotgun | George Ezra
            As It Was | Harry Styles
            Watermelon Sugar | Harry Styles
            Pantropiko | BINI
            Raining in Manila | Lola Amour
            Summer | Calvin Harris
            Wake Me Up | Avicii
            Espresso | Sabrina Carpenter
        """),
        Mood("inuman|video ?oke|karaoke|tagay|sing ?along|kantahan|lasing", """
            Ang Huling El Bimbo | Eraserheads
            Narda | Kamikazee
            Halaga | Parokya ni Edgar
            Inuman Na | Parokya ni Edgar
            Laklak | Teeth
            Beer | Itchyworms
            Akin Ka Na Lang | Itchyworms
            Jopay | Mayonnaise
            Buwan | Juan Karlos
            Magbalik | Callalily
            Your Love | Alamid
            Hinahanap-Hanap Kita | Rivermaya
            214 | Rivermaya
            Noypi | Bamboo
            My Way | Frank Sinatra
            Bohemian Rhapsody | Queen
            Livin' on a Prayer | Bon Jovi
            Don't Stop Believin' | Journey
            Faithfully | Journey
            I Want It That Way | Backstreet Boys
            Zombie | The Cranberries
            Total Eclipse of the Heart | Bonnie Tyler
        """),
        Mood("afro ?beat|afro\\b|amapiano|africa", """
            Essence | Wizkid
            Last Last | Burna Boy
            On the Low | Burna Boy
            Calm Down | Rema
            Love Nwantiti | CKay
            Water | Tyla
            Rush | Ayra Starr
            Fall | Davido
            Unavailable | Davido
            Peru | Fireboy DML
            Joha | Asake
            Lonely at the Top | Asake
            Jerusalema | Master KG
            Free Mind | Tems
            Soweto | Victony
            Ye | Burna Boy
            Come Closer | Wizkid
            Johnny | Yemi Alade
        """),
        Mood("jazz|swing|bossa|elegant|dinner|classy", """
            Feeling Good | Nina Simone
            Fly Me to the Moon | Frank Sinatra
            Take Five | The Dave Brubeck Quartet
            So What | Miles Davis
            The Girl from Ipanema | Stan Getz
            What a Wonderful World | Louis Armstrong
            La Vie en rose | Louis Armstrong
            Summertime | Ella Fitzgerald
            Dream a Little Dream of Me | Ella Fitzgerald
            At Last | Etta James
            Don't Know Why | Norah Jones
            Come Away with Me | Norah Jones
            Smooth Operator | Sade
            The Way You Look Tonight | Frank Sinatra
            Sway | Michael Bublé
            Feeling Good | Michael Bublé
            From the Start | Laufey
            Valentine | Laufey
            Cantaloupe Island | Herbie Hancock
            My Funny Valentine | Chet Baker
        """),
        Mood("country|cowboy|line danc", """
            Take Me Home, Country Roads | John Denver
            Jolene | Dolly Parton
            Tennessee Whiskey | Chris Stapleton
            Cruise | Florida Georgia Line
            Man! I Feel Like a Woman! | Shania Twain
            Friends in Low Places | Garth Brooks
            Achy Breaky Heart | Billy Ray Cyrus
            Cotton Eye Joe | Rednex
            Wagon Wheel | Darius Rucker
            Before He Cheats | Carrie Underwood
            A Bar Song (Tipsy) | Shaboozey
            Last Night | Morgan Wallen
            TEXAS HOLD 'EM | Beyoncé
            Ring of Fire | Johnny Cash
            Chattahoochee | Alan Jackson
            Boot Scootin' Boogie | Brooks & Dunn
        """),
        Mood("trap\\b|drill\\b", """
            SICKO MODE | Travis Scott
            goosebumps | Travis Scott
            FE!N | Travis Scott
            Mask Off | Future
            HUMBLE. | Kendrick Lamar
            Bad and Boujee | Migos
            Dior | Pop Smoke
            Welcome to the Party | Pop Smoke
            For the Night | Pop Smoke
            Body | Tion Wayne
            Panda | Desiigner
            rockstar | Post Malone
            Lucid Dreams | Juice WRLD
            Jumpman | Drake & Future
            Black Beatles | Rae Sremmurd
            No Flockin | Kodak Black
        """),
        // The widest ones last: "party" says little next to another word.
        Mood("pop\\b|pop hits|top hits|billboard|chart", """
            Blinding Lights | The Weeknd
            Save Your Tears | The Weeknd
            Levitating | Dua Lipa
            Don't Start Now | Dua Lipa
            Shape of You | Ed Sheeran
            Uptown Funk | Mark Ronson
            Bad Romance | Lady Gaga
            Abracadabra | Lady Gaga
            Die With A Smile | Lady Gaga
            Shake It Off | Taylor Swift
            Cruel Summer | Taylor Swift
            Espresso | Sabrina Carpenter
            Please Please Please | Sabrina Carpenter
            BIRDS OF A FEATHER | Billie Eilish
            bad guy | Billie Eilish
            Flowers | Miley Cyrus
            As It Was | Harry Styles
            APT. | ROSÉ
            Sorry | Justin Bieber
            Peaches | Justin Bieber
            Firework | Katy Perry
            Teenage Dream | Katy Perry
            24K Magic | Bruno Mars
            That's What I Like | Bruno Mars
            One Last Time | Ariana Grande
            Into You | Ariana Grande
        """),
    )

    private val party = Mood("party|dance|dancing|sayawan|birthday|debut|remix|club|turn up|walwal|celebrat", """
        I Gotta Feeling | Black Eyed Peas
        Uptown Funk | Mark Ronson
        Yeah! | Usher
        DJ Got Us Fallin' in Love | Usher
        Low | Flo Rida
        Get Low | Dillon Francis & DJ Snake
        Party Rock Anthem | LMFAO
        Sexy and I Know It | LMFAO
        Don't Stop the Music | Rihanna
        We Found Love | Rihanna
        Where Have You Been | Rihanna
        Timber | Pitbull
        Give Me Everything | Pitbull
        Hotel Room Service | Pitbull
        Just Dance | Lady Gaga
        Poker Face | Lady Gaga
        Till the World Ends | Britney Spears
        TiK ToK | Kesha
        On the Floor | Jennifer Lopez
        Crazy in Love | Beyoncé
        Lean On | Major Lazer
        Levitating | Dua Lipa
        24K Magic | Bruno Mars
        Danza Kuduro | Don Omar
        Titanium | David Guetta
        This Is How We Do It | Montell Jordan
        Pantropiko | BINI
        Gento | SB19
        APT. | ROSÉ
        Super Bass | Nicki Minaj
    """)

    /** Songs for [wish], or none when it isn't a mood it knows. "Party" only counts when that's all you said. */
    fun songs(wish: String): List<Pick> =
        if (isLiteral(wish)) emptyList() else if (isMood(wish)) of(wish) else if (!wish.startsWith("http", true) && party.words.containsMatchIn(wish)) party.songs else emptyList()

    /** Whether [wish] names a mood or a kind of music, so songs with those words in the title aren't what is meant. */
    fun isVibe(wish: String) = !isLiteral(wish) && (isMood(wish) || party.words.containsMatchIn(wish))

    fun isLiteral(wish: String) = literal.containsMatchIn(wish)

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Whether [wish] is the name of a well-known song, though it sounds like a mood: "Dancing Queen", "Take Five". */
    fun isTitle(wish: String): Boolean {
        if (wish.trim().count { it == ' ' } == 0) return false
        val w = plain(wish)
        return (moods + party).any { m -> m.songs.any { p -> plain(p.title).let { it == w || it + plain(p.artist) == w || plain(p.artist) + it == w } } }
    }

    private val filipino = Regex("\\b(ang|ng|mga|sa|ko|mo|ka|ikaw|ako|kung|hindi|di|na|pa|lang|naman|mahal|puso|mundo|sayo|kita|tayo|bakit|paano|aking|iyong)\\b", RegexOption.IGNORE_CASE)

    /** Songs people play next to this one: from the moods it, or its artist, belongs to. None when it's unknown. */
    fun like(title: String, artist: String): List<Pick> {
        val by = plain(artist)
        val exact = moods.filter { m -> m.songs.any { plain(it.title) == plain(title) && plain(it.artist) == by } }
        val near = exact.ifEmpty { moods.filter { m -> by.length >= 3 && m.songs.any { plain(it.artist) == by } } }
        // Two Filipino words at least: "sa" alone could be anything.
        val from = near.ifEmpty { if (filipino.findAll(title).count() >= 2) moods.filter { m -> m.words.containsMatchIn("opm") } else emptyList() }
        // Songs that share the most moods with it suit it best.
        return from.flatMap { it.songs }.groupBy { plain(it.title) }.values.sortedByDescending { it.size }.map { it.first() }.filter { plain(it.title) != plain(title) }.take(24)
    }

    /** Music that does carry its name in the titles, and changes too fast for a list. */
    private val literal = Regex("budots|bomb ?tek|tekno pinoy", RegexOption.IGNORE_CASE)

    /**
     * Rotating era & mood sub-seed search queries per genre so launching the same genre consecutively
     * hits fresh search queries and distinct discovery offsets instead of repeating page 1.
     */
    fun subSeeds(wish: String): List<String> {
        val w = wish.trim()
        if (w.isEmpty() || w.startsWith("http", true)) return listOf(w)
        val lower = w.lowercase()
        val matched = when {
            Regex("r ?& ?b\\b|rnb\\b|r and b|slow ?jam|soul\\b").containsMatchIn(lower) -> listOf(
                "90s r&b classics",
                "2000s r&b throwbacks",
                "modern r&b hits",
                "r&b slow jams neo soul",
                "r&b club remixes",
                "pinoy opm r&b chill",
            )
            Regex("budots|bomb ?tek|tekno pinoy").containsMatchIn(lower) -> listOf(
                "budots remix 2025",
                "budots viral dance remix",
                "budots club disco remix",
                "budots classic fiesta remix",
                "tekno pinoy budots",
            )
            Regex("opm|pinoy|filipino|tagalog|fiesta").containsMatchIn(lower) -> listOf(
                "opm hits 2024 2025",
                "opm classic band hits",
                "opm pop dance hits",
                "opm chill r&b hugot",
                "pinoy party hits",
            )
            Regex("k-?pop").containsMatchIn(lower) -> listOf(
                "kpop dance hits 2024 2025",
                "kpop 3rd gen classics",
                "kpop girl group hits",
                "kpop club bangers",
                "kpop boy group hits",
            )
            Regex("80s|80'?s|eighties|new wave").containsMatchIn(lower) -> listOf(
                "80s pop dance hits",
                "80s new wave classics",
                "80s disco funk anthems",
                "80s rock classics",
                "80s synthpop hits",
            )
            Regex("rock\\b|metal|punk|grunge").containsMatchIn(lower) -> listOf(
                "classic rock anthems",
                "2000s alt rock hits",
                "90s grunge rock hits",
                "opm rock classics",
                "pop punk party rock",
            )
            Regex("reggae|dancehall|dub").containsMatchIn(lower) -> listOf(
                "roots reggae classics",
                "dancehall party hits",
                "island reggae chill",
                "pinoy reggae tropical",
                "modern reggae pop",
            )
            Regex("sexy|sensual|seductive|twerk|naughty").containsMatchIn(lower) -> listOf(
                "2000s sexy r&b club hits",
                "sensual r&b slow jams",
                "reggaeton dancehall party",
                "pop club dance bangers",
                "hip hop sexy club classics",
            )
            Regex("hip[- ]?hop|rap\\b|trap").containsMatchIn(lower) -> listOf(
                "2000s hip hop club hits",
                "90s golden era hip hop",
                "modern hip hop bangers",
                "pinoy hip hop rap hits",
                "hip hop party classics",
            )
            Regex("house|edm|techno|trance|club|party|dance").containsMatchIn(lower) -> listOf(
                "$w club anthems",
                "$w 2010s throwback hits",
                "$w 2024 2025 dance hits",
                "$w festival remixes",
                "$w house party grooves",
            )
            else -> listOf(
                "$w top hits",
                "$w classics",
                "$w club remix",
                "$w viral songs",
                "$w fresh new music",
            )
        }
        return matched.distinctBy { it.lowercase() }
    }
}
