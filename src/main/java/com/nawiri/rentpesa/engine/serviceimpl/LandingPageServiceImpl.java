package com.nawiri.rentpesa.engine.serviceimpl;

import com.nawiri.rentpesa.engine.dto.LandingPageCumulative;
import com.nawiri.rentpesa.engine.entity.LandingPage;
import com.nawiri.rentpesa.engine.entity.Product;
import com.nawiri.rentpesa.engine.repository.LandingPageRepository;
import com.nawiri.rentpesa.engine.repository.ProductRepository;
import com.nawiri.rentpesa.engine.service.LandingPageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class LandingPageServiceImpl implements LandingPageService {

    private final LandingPageRepository landingPageRepository;
    private final ProductRepository productRepository;

    @Override
    public List<LandingPage> findAll() {
        return landingPageRepository.findAll();
    }

    @Override
    public LandingPageCumulative findAllLandingPageContentCumulative() {
        List<LandingPage> landingPages = landingPageRepository.findAll();
        LandingPage sliders = null;
        LandingPage bestSellers = null;
        for (LandingPage l : landingPages){
            if ("Main Sliders".equals(l.getName())){
                sliders = l;
            } else if ("Best Sellers".equals(l.getName())){
                bestSellers = l;
            }
        }

        List<Product> products = productRepository.getLandingPageProducts(PageRequest.of(0,4));
        products.forEach(x -> {

        });

        List<Product> prods = productRepository.findAllByOrderByIdAsc(1);
        List<Product> discounts = prods.stream().filter((x) -> "Laptops".equalsIgnoreCase(x.getSubcategory())).limit(10).collect(Collectors.toList());
        List<Product> bestSelling = prods.stream().filter((x) -> "Computer Accessories".equalsIgnoreCase(x.getSubcategory())).limit(4).collect(Collectors.toList());
        List<Product> featured = prods.stream().filter((x) -> "All In One Desktops".equalsIgnoreCase(x.getSubcategory())).limit(10).collect(Collectors.toList());
        List<Product> topPicks = prods.stream().filter((x) -> "CPUs".equalsIgnoreCase(x.getSubcategory())).limit(10).collect(Collectors.toList());
        List<Product> printers = prods.stream().filter((x) -> "Printers".equalsIgnoreCase(x.getSubcategory())).limit(4).collect(Collectors.toList());
        List<Product> tablets = prods.stream().filter((x) -> "Tablets".equalsIgnoreCase(x.getSubcategory())).limit(4).collect(Collectors.toList());
        List<Product> headPhonesEarBuds = prods.stream().filter((x) -> "Head Phones and Ear Buds".equalsIgnoreCase(x.getSubcategory())).limit(4).collect(Collectors.toList());
        List<Product> gaming = prods.stream().filter((x) -> "Gaming".equalsIgnoreCase(x.getSubcategory())).limit(4).collect(Collectors.toList());
        LandingPageCumulative landingPageCumulative = LandingPageCumulative.builder()
                .sliders(sliders)
                .bestSellers(bestSellers)
                .products1(discounts)
                .products2(bestSelling)
                .products3(featured)
                .products4(topPicks)
                .printers(printers)
                .tablets(tablets)
                .headphonesearbuds(headPhonesEarBuds)
                .gaming(gaming)
                .build();
        log.info("landingPageCumulative {}", landingPageCumulative);
        return landingPageCumulative;
    }

    @Override
    public List<LandingPage> findAllLandingPageContentByStatus(int status) {
        return landingPageRepository.findAllByStatus(status);
    }
}
